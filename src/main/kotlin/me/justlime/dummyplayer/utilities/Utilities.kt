package me.justlime.dummyplayer.utilities

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.hypixel.hytale.protocol.PlayerSkin
import com.hypixel.hytale.server.core.NameMatching
import com.hypixel.hytale.server.core.auth.ServerAuthManager
import com.hypixel.hytale.server.core.cosmetics.CosmeticsModule
import com.hypixel.hytale.server.core.modules.entity.player.PlayerSkinComponent
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.Universe
import me.justlime.dummyplayer.service.DummyPlayerService
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.*
import java.util.concurrent.CompletableFuture

object Utilities {

    private val httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build()

    fun generateDefaultSkin(): PlayerSkin {
        return CosmeticsModule.get().generateRandomSkin(Random())
    }

    /**
     * Resolves a player's skin by checking currently online real players first,
     * then PlayerDB / local player storage / Hytale profile service.
     */
    fun getSkin(username: String): CompletableFuture<PlayerSkin?> {
        val cleanName = username.trim()
        if (cleanName.isBlank()) return CompletableFuture.completedFuture(null)

        return getOnlinePlayerSkin(cleanName).thenCompose { onlineSkin ->
            if (onlineSkin != null) {
                CompletableFuture.completedFuture(onlineSkin)
            } else {
                fetchSkinInternal(cleanName, forceApi = false)
            }
        }
    }

    /**
     * Force refreshes a player's skin from PlayerDB, falling back to an online player
     * or Hytale profile service + local player storage if unavailable.
     */
    fun refreshSkin(username: String): CompletableFuture<PlayerSkin?> {
        val cleanName = username.trim()
        if (cleanName.isBlank()) return CompletableFuture.completedFuture(null)

        return fetchSkinInternal(cleanName, forceApi = true).thenCompose { refreshedSkin ->
            if (refreshedSkin != null) {
                CompletableFuture.completedFuture(refreshedSkin)
            } else {
                getOnlinePlayerSkin(cleanName)
            }
        }
    }

    /**
     * Validates and strips any unknown cosmetic attachments so the returned skin
     * can always produce a valid player model on this server, falling back to a
     * default generated skin if required parts cannot be recovered.
     */
    fun ensureValidSkin(skin: PlayerSkin?): PlayerSkin {
        return sanitizeSkin(skin) ?: generateDefaultSkin()
    }

    /**
     * Validates and sanitizes an optional [PlayerSkin] against the server's
     * [CosmeticsModule], returning null if [skin] is null or cannot be repaired.
     */
    fun sanitizeSkin(skin: PlayerSkin?): PlayerSkin? {
        if (skin == null) return null
        val cosmetics = CosmeticsModule.get()
        val copy = copySkin(skin)
        var fallback: PlayerSkin? = null

        repeat(20) {
            try {
                cosmetics.validateSkin(copy)
                return copy
            } catch (e: CosmeticsModule.InvalidSkinException) {
                fun fallbackSkin(): PlayerSkin {
                    return fallback ?: cosmetics.generateRandomSkin(Random()).also { fallback = it }
                }
                when (e.partType) {
                    "face" -> copy.face = fallbackSkin().face
                    "ears" -> copy.ears = fallbackSkin().ears
                    "mouth" -> copy.mouth = fallbackSkin().mouth
                    "body" -> copy.bodyCharacteristic = fallbackSkin().bodyCharacteristic
                    "underwear" -> copy.underwear = fallbackSkin().underwear
                    "eyes" -> copy.eyes = fallbackSkin().eyes
                    "skin feature" -> copy.skinFeature = null
                    "eyebrows" -> copy.eyebrows = null
                    "pants" -> copy.pants = null
                    "overpants" -> copy.overpants = null
                    "shoes" -> copy.shoes = null
                    "undertop" -> copy.undertop = null
                    "overtop" -> copy.overtop = null
                    "gloves" -> copy.gloves = null
                    "head accessory" -> copy.headAccessory = null
                    "face accessory" -> copy.faceAccessory = null
                    "ear accessory" -> copy.earAccessory = null
                    "haircut" -> copy.haircut = null
                    "facial hair" -> copy.facialHair = null
                    "cape" -> copy.cape = null
                    else -> return null
                }
            }
        }
        return null
    }

    private fun copySkin(skin: PlayerSkin): PlayerSkin {
        return PlayerSkin(
            skin.bodyCharacteristic,
            skin.underwear,
            skin.face,
            skin.eyes,
            skin.ears,
            skin.mouth,
            skin.facialHair,
            skin.haircut,
            skin.eyebrows,
            skin.pants,
            skin.overpants,
            skin.undertop,
            skin.overtop,
            skin.shoes,
            skin.headAccessory,
            skin.faceAccessory,
            skin.earAccessory,
            skin.skinFeature,
            skin.gloves,
            skin.cape
        )
    }

    private fun getOnlinePlayerSkin(username: String): CompletableFuture<PlayerSkin?> {
        val realPlayers = Universe.get().players.filter { DummyPlayerService.getDummy(it.uuid) == null }
        val onlinePlayer = NameMatching.EXACT_IGNORE_CASE.find(realPlayers, username, PlayerRef::getUsername)
            ?: return CompletableFuture.completedFuture(null)

        val entityRef = onlinePlayer.reference
        if (entityRef != null && entityRef.isValid) {
            val world = entityRef.store.externalData.world
            val readSkin = {
                if (entityRef.isValid) {
                    val component = entityRef.store.getComponent(entityRef, PlayerSkinComponent.getComponentType())
                    sanitizeSkin(component?.playerSkin)
                } else {
                    null
                }
            }
            if (world.isInThread) {
                return CompletableFuture.completedFuture(readSkin())
            }
            return CompletableFuture.supplyAsync(readSkin, world).exceptionally { null }
        }

        val holderSkin = onlinePlayer.holder?.getComponent(PlayerSkinComponent.getComponentType())?.playerSkin
        return CompletableFuture.completedFuture(sanitizeSkin(holderSkin))
    }

    private fun fetchSkinInternal(username: String, forceApi: Boolean): CompletableFuture<PlayerSkin?> {
        println("[DummyPlayer] ${if (forceApi) "Refreshing" else "Fetching"} skin for '$username'...")

        val encodedUsername = URLEncoder.encode(username, StandardCharsets.UTF_8).replace("+", "%20")
        val request = HttpRequest.newBuilder()
            .uri(URI.create("https://playerdb.co/api/player/hytale/$encodedUsername"))
            .header("User-Agent", "Hytale-Plugin-DummyPlayer/1.0")
            .timeout(Duration.ofSeconds(5))
            .GET()
            .build()

        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
            .thenCompose { response ->
                if (response.statusCode() != 200) {
                    println("[DummyPlayer] PlayerDB returned HTTP ${response.statusCode()} for '$username'; trying profile/storage fallback.")
                    return@thenCompose getSkinFromProfileAndStorage(username)
                }

                try {
                    val root = JsonParser.parseString(response.body()).asJsonObject

                    if (root.get("success")?.asBoolean != true) {
                        println("[DummyPlayer] User '$username' not found in PlayerDB.")
                        return@thenCompose getSkinFromProfileAndStorage(username)
                    }

                    val data = root.getAsJsonObject("data")
                    val player = data.getAsJsonObject("player")

                    val uuid = UUID.fromString(player.get("id").asString)
                    val apiSkin = sanitizeSkin(parseSkinFromPlayerDB(player))

                    if (forceApi) {
                        if (apiSkin != null) {
                            println("[DummyPlayer] Refreshed skin from API.")
                            return@thenCompose CompletableFuture.completedFuture(apiSkin)
                        }
                        return@thenCompose getSkinByUuid(uuid)
                    }

                    return@thenCompose getSkinByUuid(uuid).thenApply { localSkin ->
                        if (localSkin != null) {
                            println("[DummyPlayer] Found local skin, using cached player data.")
                            localSkin
                        } else {
                            apiSkin
                        }
                    }
                } catch (e: Exception) {
                    println("[DummyPlayer] Error parsing skin: ${e.message}")
                    return@thenCompose getSkinFromProfileAndStorage(username)
                }
            }
            .exceptionallyCompose { e ->
                println("[DummyPlayer] Network failed for '$username': ${e.cause?.message ?: e.message}")
                getSkinFromProfileAndStorage(username)
            }
    }

    private fun getSkinFromProfileAndStorage(username: String): CompletableFuture<PlayerSkin?> {
        return try {
            val authManager = ServerAuthManager.getInstance()
            val token = authManager.sessionToken
            if (token.isNullOrBlank()) {
                return CompletableFuture.completedFuture(null)
            }

            authManager.profileServiceClient.getProfileByUsernameAsync(username, token)
                .thenCompose { profile ->
                    val uuid = profile?.uuid
                    if (uuid == null) {
                        CompletableFuture.completedFuture(null)
                    } else {
                        getSkinByUuid(uuid)
                    }
                }
                .exceptionally { null }
        } catch (_: Exception) {
            CompletableFuture.completedFuture(null)
        }
    }

    /**
     * Attempts to load the skin from Hytale's internal disk storage.
     */
    fun getSkinByUuid(uuid: UUID): CompletableFuture<PlayerSkin?> {
        val playerStorage = Universe.get().playerStorage

        return playerStorage.load(uuid)
            .thenApply { entityStore ->
                if (entityStore == null) return@thenApply null

                val skinComponent = entityStore.getComponent(PlayerSkinComponent.getComponentType())
                sanitizeSkin(skinComponent?.playerSkin)
            }
            .exceptionally {
                println("[DummyPlayer] Disk load failed: ${it.message}")
                null
            }
    }

    private fun parseSkinFromPlayerDB(playerJson: JsonObject): PlayerSkin? {
        if (!playerJson.has("skin") || playerJson.get("skin").isJsonNull) {
            return null
        }

        val skinElement = playerJson.get("skin")
        if (!skinElement.isJsonObject) {
            return null
        }

        val parsed = CosmeticsModule.get().parseSkinFromJson(skinElement.toString())
        if (parsed != null) {
            return parsed
        }

        val skin = skinElement.asJsonObject
        fun get(key: String): String? {
            val element = skin.get(key)
            return if (element != null && !element.isJsonNull) element.asString else null
        }

        return PlayerSkin(
            get("bodyCharacteristic"),
            get("underwear"),
            get("face"),
            get("eyes"),
            get("ears"),
            get("mouth"),
            get("facialHair"),
            get("haircut"),
            get("eyebrows"),
            get("pants"),
            get("overpants"),
            get("undertop"),
            get("overtop"),
            get("shoes"),
            get("headAccessory"),
            get("faceAccessory"),
            get("earAccessory"),
            get("skinFeature"),
            get("gloves"),
            get("cape")
        )
    }
}