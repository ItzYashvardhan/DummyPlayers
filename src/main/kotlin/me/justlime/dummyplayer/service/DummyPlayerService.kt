package me.justlime.dummyplayer.service

import com.google.gson.Gson
import com.hypixel.hytale.assetstore.map.AssetMapWithIndexes
import com.hypixel.hytale.component.Component
import com.hypixel.hytale.component.ComponentType
import com.hypixel.hytale.component.Holder
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.math.vector.Rotation3f
import com.hypixel.hytale.math.vector.Rotation3fc
import com.hypixel.hytale.math.vector.Transform
import com.hypixel.hytale.protocol.NetworkChannel
import com.hypixel.hytale.protocol.PlayerSkin
import com.hypixel.hytale.protocol.Position
import com.hypixel.hytale.protocol.ProtocolSettings
import com.hypixel.hytale.protocol.packets.interface_.AddToServerPlayerList
import com.hypixel.hytale.protocol.packets.interface_.RemoveFromServerPlayerList
import com.hypixel.hytale.protocol.packets.interface_.ServerPlayerListPlayer
import com.hypixel.hytale.protocol.packets.stream.StreamType
import com.hypixel.hytale.protocol.packets.voice.RelayedVoiceData
import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.asset.type.model.config.Model
import com.hypixel.hytale.server.core.asset.type.model.config.ModelAsset
import com.hypixel.hytale.server.core.auth.PlayerAuthentication
import com.hypixel.hytale.server.core.cosmetics.CosmeticsModule
import com.hypixel.hytale.server.core.entity.InteractionManager
import com.hypixel.hytale.server.core.entity.UUIDComponent
import com.hypixel.hytale.server.core.entity.entities.Player
import com.hypixel.hytale.server.core.entity.entities.player.data.PlayerRespawnPointData
import com.hypixel.hytale.server.core.entity.nameplate.Nameplate
import com.hypixel.hytale.server.core.io.ProtocolVersion
import com.hypixel.hytale.server.core.modules.entity.component.*
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent
import com.hypixel.hytale.server.core.modules.entity.player.ChunkTracker
import com.hypixel.hytale.server.core.modules.entity.player.PlayerSkinComponent
import com.hypixel.hytale.server.core.modules.entity.tracker.EntityTrackerSystems
import com.hypixel.hytale.server.core.modules.interaction.InteractionModule
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.Universe
import com.hypixel.hytale.server.core.universe.world.World
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.NPCPlugin
import com.hypixel.hytale.server.npc.asset.builder.Builder
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport
import com.hypixel.hytale.server.npc.components.NPCComponent
import com.hypixel.hytale.server.npc.interactions.NPCInteractionSimulationHandler
import com.hypixel.hytale.server.npc.role.Role
import com.hypixel.hytale.server.npc.role.support.RoleStats
import com.hypixel.hytale.server.npc.systems.RoleChangeSystem
import com.hypixel.hytale.server.npc.util.expression.ExecutionContext
import me.justlime.dummyplayer.DummyPlayerPlugin
import me.justlime.dummyplayer.channels.DummyChannelConnection
import me.justlime.dummyplayer.component.DummyPlayerComponent
import me.justlime.dummyplayer.component.DummyRespawnTimerComponent
import me.justlime.dummyplayer.configuration.DummyPlayerConfig
import me.justlime.dummyplayer.listener.DummyPlayerEvent
import me.justlime.dummyplayer.model.enums.DummyValidationResult
import me.justlime.dummyplayer.network.DummyPacketHandler
import me.justlime.dummyplayer.utilities.Utilities
import org.joml.Vector3d
import org.joml.Vector3i
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit


object DummyPlayerService {

    private val gson = Gson()
    private val dummies = ConcurrentHashMap<UUID, PlayerRef>()
    private val holders = ConcurrentHashMap<UUID, Holder<EntityStore>>()

    // ===========================================================================================
    // SPAWNING
    // ===========================================================================================
    fun spawnDummy(
        world: World,
        store: Store<EntityStore>,
        ref: Ref<EntityStore>?,
        username: String,
        ping: Long,
        position: Vector3d,
        rotation: Rotation3f,
        skin: PlayerSkin,
        roleName: String? = null,
        immune: Boolean = false,
        persistent: Boolean = false
    ): CompletableFuture<DummyValidationResult> {
        val uuid = getDummyUUID(username)

        val existingRef = getDummy(uuid)
        if (existingRef != null) {
            if (existingRef.isValid) {
                return CompletableFuture.completedFuture(DummyValidationResult.AlreadyExists(existingRef))
            }
            dummies.remove(uuid)
            holders.remove(uuid)
        }

        val effectiveRole = roleName?.takeIf { it.isNotBlank() }
            ?: DummyPlayerPlugin.instance.config.get()?.resolvedDefaultRole()
            ?: DummyPlayerConfig.DEFAULT_ROLE

        // Core Network Objects
        val holder = EntityStore.REGISTRY.newHolder()
        val channelConnection = DummyChannelConnection()
        val protocolVersion = ProtocolVersion(ProtocolSettings.PROTOCOL_VERSION)
        val authentication = PlayerAuthentication(uuid, username)
        val dummyHandler = DummyPacketHandler(channelConnection, protocolVersion, authentication, ping)
        for (nc in NetworkChannel.VALUES) {
            dummyHandler.setChannel(nc, channelConnection)
        }
        val event = DummyPlayerEvent.setupConnect(dummyHandler, username, uuid, authentication)
        if (event != null && event.isCancelled) {
            val reason = event.reason.rawText ?: "Connection rejected."
            return CompletableFuture.completedFuture(DummyValidationResult.ConnectionDenied(reason))
        }

        // Setup Entity
        val chunkTracker = ChunkTracker()
        val spawnRot = Rotation3f(rotation.x, rotation.y, rotation.z)
        val spawnPos = Vector3d(position.x, position.y + 1.0, position.z)
        val spawnTransform = Transform(spawnPos, spawnRot)
        val dummyRef = PlayerRef(holder, uuid, username, "en_US", dummyHandler, chunkTracker)
        println("Setting up Components")
        setupHolderComponents(
            holder = holder,
            dummyRef = dummyRef,
            chunkTracker = chunkTracker,
            uuid = uuid,
            skin = skin,
            dummyHandler = dummyHandler,
            username = username,
            spawnPos = spawnPos,
            spawnRot = spawnRot,
            world = world,
            roleName = effectiveRole,
            ping = ping,
            immune = immune,
            persistent = persistent
        )

        // Add to World
        println("Adding Dummy Player to world")
        val result: CompletableFuture<DummyValidationResult> =
            world.addPlayer(dummyRef, spawnTransform)?.thenApply { addedPlayerRef ->
                val entityRef = addedPlayerRef?.reference
                if (addedPlayerRef != null && addedPlayerRef.isValid && entityRef != null && entityRef.isValid) {
                    dummies[uuid] = dummyRef
                    holders[uuid] = holder
                    tabListAddPlayer(world, uuid, username)
                    if (persistent) {
                        world.execute {
                            if (entityRef.isValid) {
                                persistDummyState(entityRef, world.entityStore.store, world, username, ping, effectiveRole)
                            }
                        }
                    }
                    DummyValidationResult.Success(dummyRef, dummyRef)
                } else DummyValidationResult.Failure("Invalid dummy reference")
            } ?: CompletableFuture.completedFuture(DummyValidationResult.Failure("Failed to add dummy to the world"))
        println("Connecting dummy Player to world")
        DummyPlayerEvent.connect(holder, dummyRef, world)
        return result
    }

    fun setPlayerCustomSpawn(
        playerReference: Ref<EntityStore?>,
        store: Store<EntityStore>,
        worldName: String,
        customPos: Vector3d,
        customRotation: Rotation3f,
        spawnName: String = "Dummy Spawn"
    ) {
        val playerComponent = store.getComponent(playerReference, Player.getComponentType()) as? Player ?: return
        val worldData = playerComponent.playerConfigData.getPerWorldData(worldName)
        val blockPos = Vector3i(
            customPos.x.toInt(),
            customPos.y.toInt(),
            customPos.z.toInt()
        )
        val dummyCustomSpawn = PlayerRespawnPointData(blockPos, customPos, spawnName)
        worldData.setRespawnPoints(arrayOf(dummyCustomSpawn))
    }

    // ===========================================================================================
    // UPDATING (Visuals)
    // ===========================================================================================

    /**
     * Updates the skin and model of an existing dummy.
     * @return true if successful, false if dummy not found or invalid
     */
    fun updateSkin(dummyRef: PlayerRef, newSkin: PlayerSkin): Boolean {
        val entity = dummyRef.reference ?: return false
        if (!entity.isValid) return false
        val store = entity.store
        val safeSkin = Utilities.ensureValidSkin(newSkin)
        val skinComponent = PlayerSkinComponent(safeSkin)
        store.putComponent(entity, PlayerSkinComponent.getComponentType(), skinComponent)

        val newModel = CosmeticsModule.get().createModel(safeSkin)
        if (newModel != null) {
            val modelComponent = ModelComponent(newModel)
            store.putComponent(entity, ModelComponent.getComponentType(), modelComponent)
        }
        store.getComponent(entity, DummyPlayerComponent.getComponentType())?.let { dummyComp ->
            dummyComp.savedSkinJson = serializeSkin(safeSkin)
        }
        return true
    }

    // ===========================================================================================
    // UTILITIES
    // ===========================================================================================
    fun deleteDummy(username: String): Boolean {
        val uuid = getDummyUUID(username)
        DummyUIProxyService.unbindDummy(uuid)
        DummyHealthHudService.onDummyRemoved(uuid)
        val dummyRef = dummies.remove(uuid) ?: return false
        holders.remove(uuid)
        val cfg = DummyPlayerPlugin.instance.config.get()
        if (cfg != null && cfg.removePersistentRecord(dummyRef.username)) {
            DummyPlayerPlugin.instance.config.save()
        }
        try {
            Universe.get().playerStorage.remove(uuid)
        } catch (_: Exception) {
        }
        val entity = dummyRef.reference
        if (entity != null && entity.isValid) {
            val world = entity.store.externalData.world
            tabListRemovePlayer(world, uuid)
        } else {
            tabListRemovePlayer(null, uuid)
        }
        try {
            dummyRef.packetHandler.channel.closeConnection()
        } catch (_: Exception) {
            // Ignore if already closed
        }
        dummyRef.packetHandler.disconnect(Message.raw("Dummy deleted by admin."))
        return true
    }

    fun getDummy(name: String): PlayerRef? = dummies[getDummyUUID(name)]

    fun getDummy(uuid: UUID): PlayerRef? = dummies[uuid]

    fun getDummyUUID(username: String): UUID {
        val normalized = username.trim().lowercase(Locale.ROOT)
        return UUID.nameUUIDFromBytes("Dummy:$normalized".toByteArray(Charsets.UTF_8))
    }

    fun getDummyNames(): List<String> {
        return dummies.values.map { it.username }
    }

    fun getAllDummies(): Collection<PlayerRef> {
        return dummies.values
    }

    fun setRole(dummyName: String, roleName: String) {
        val ref = getDummy(dummyName)?.reference ?: return
        val store = ref.store
        val entityComponent = NPCComponent.getComponentType()
        if (entityComponent == null) {
            Message.raw("Unable to change role because entity component is null")
            return
        }

        val npc = store.getComponent(ref, entityComponent)
        if (npc == null) {
            Message.raw("Unable to change role because entity component is not registered")
            return
        }

        val npcRole = npc.role
        if (npcRole == null) {
            Message.raw("Unable to change role because npc role is not found")
            return
        }

        val roleIndex = NPCPlugin.get().getIndex(roleName)
        RoleChangeSystem.requestRoleChange(ref, npcRole, roleIndex, true, store)

        val cfg = DummyPlayerPlugin.instance.config.get()
        val dummyComp = store.getComponent(ref, DummyPlayerComponent.getComponentType())
        if (cfg != null && dummyComp?.isPersistent == true) {
            val dummyRef = store.getComponent(ref, PlayerRef.getComponentType())
            val world = store.externalData.world
            val uname = dummyRef?.username ?: dummyName
            cfg.upsertPersistentRecord(
                DummyPlayerConfig.PersistentDummyRecord(
                    username = uname,
                    ping = dummyComp.simulatedPingMs,
                    worldName = world.name,
                    roleName = roleName
                )
            )
            DummyPlayerPlugin.instance.config.save()
        }
    }

    fun setImmune(dummyName: String, immune: Boolean?): Boolean? {
        val ref = getDummy(dummyName)?.reference ?: return null
        if (!ref.isValid) return null
        val store = ref.store
        val dummyComp = store.getComponent(ref, DummyPlayerComponent.getComponentType()) ?: return null
        val next = immune ?: !dummyComp.isImmune
        dummyComp.isImmune = next
        if (next) {
            dummyComp.hitCount = 0
            dummyComp.totalDamageTaken = 0f
        }
        return next
    }

    fun setPersistent(dummyName: String, persistent: Boolean?): Boolean? {
        val dummyRef = getDummy(dummyName) ?: return null
        val ref = dummyRef.reference ?: return null
        if (!ref.isValid) return null
        val store = ref.store
        val world = store.externalData.world
        val dummyComp = store.getComponent(ref, DummyPlayerComponent.getComponentType()) ?: return null
        val next = persistent ?: !dummyComp.isPersistent
        dummyComp.isPersistent = next

        val cfg = DummyPlayerPlugin.instance.config.get()
        if (next) {
            val npcType = NPCComponent.getComponentType()
            val npcComp = if (npcType != null) store.getComponent(ref, npcType) else null
            val roleName = npcComp?.roleName?.takeIf { it.isNotBlank() }
                ?: cfg?.resolvedDefaultRole()
                ?: DummyPlayerConfig.DEFAULT_ROLE
            persistDummyState(ref, store, world, dummyRef.username, dummyComp.simulatedPingMs, roleName)
        } else {
            if (cfg != null && cfg.removePersistentRecord(dummyRef.username)) {
                DummyPlayerPlugin.instance.config.save()
            }
            try {
                Universe.get().playerStorage.remove(dummyRef.uuid)
            } catch (_: Exception) {
            }
        }
        return next
    }

    private fun persistDummyState(
        ref: Ref<EntityStore>,
        store: Store<EntityStore>,
        world: World,
        username: String,
        ping: Long,
        roleName: String
    ): CompletableFuture<Void>? {
        val dummyComp = store.getComponent(ref, DummyPlayerComponent.getComponentType()) ?: return null
        dummyComp.isPersistent = true
        if (dummyComp.savedSkinJson == null) {
            val skinComp = store.getComponent(ref, PlayerSkinComponent.getComponentType())
            if (skinComp != null) {
                dummyComp.savedSkinJson = serializeSkin(skinComp.playerSkin)
            }
        }

        val playerComp = store.getComponent(ref, Player.getComponentType())
        val transformComp = store.getComponent(ref, TransformComponent.getComponentType())
        val headRotComp = store.getComponent(ref, HeadRotation.getComponentType())
        if (playerComp != null && transformComp != null) {
            val headRot = headRotComp?.rotation ?: transformComp.rotation
            playerComp.playerConfigData.setWorld(world.name)
            playerComp.playerConfigData.getPerWorldData(world.name)
                .setLastPosition(Transform(Vector3d(transformComp.position), Rotation3f(headRot)))
        }

        val holderCopy = createShallowHolder(ref, store)
        val saveFuture = playerComp?.saveConfig(world, holderCopy, true)

        val cfg = DummyPlayerPlugin.instance.config.get()
        if (cfg != null) {
            cfg.upsertPersistentRecord(
                DummyPlayerConfig.PersistentDummyRecord(
                    username = username,
                    ping = ping,
                    worldName = world.name,
                    roleName = roleName
                )
            )
            DummyPlayerPlugin.instance.config.save()
        }
        return saveFuture
    }

    @Suppress("UNCHECKED_CAST")
    private fun createShallowHolder(ref: Ref<EntityStore>, store: Store<EntityStore>): Holder<EntityStore> {
        val holder = EntityStore.REGISTRY.newHolder()
        val archetype = store.getArchetype(ref)
        for (i in archetype.minIndex until archetype.length()) {
            val componentType = archetype.get(i) as? ComponentType<EntityStore, Component<EntityStore>> ?: continue
            val component = store.getComponent(ref, componentType) ?: continue
            holder.addComponent(componentType, component)
        }
        return holder
    }

    fun saveAllPersistentDummies() {
        val cfg = DummyPlayerPlugin.instance.config.get() ?: return
        dummies.values.toList().forEach { dummyRef ->
            val ref = dummyRef.reference ?: return@forEach
            if (!ref.isValid) return@forEach
            val store = ref.store
            val world = store.externalData.world
            val saveTask = Runnable {
                if (!ref.isValid) return@Runnable
                val dummyComp = store.getComponent(ref, DummyPlayerComponent.getComponentType()) ?: return@Runnable
                if (!dummyComp.isPersistent) return@Runnable
                val npcType = NPCComponent.getComponentType()
                val npcComp = if (npcType != null) store.getComponent(ref, npcType) else null
                val roleName = npcComp?.roleName?.takeIf { it.isNotBlank() } ?: cfg.resolvedDefaultRole()
                persistDummyState(ref, store, world, dummyRef.username, dummyComp.simulatedPingMs, roleName)
            }
            if (world.isInThread) {
                saveTask.run()
            } else if (world.isAlive) {
                try {
                    world.execute(saveTask)
                } catch (_: Exception) {
                }
            }
        }
    }

    /**
     * Runs on ShutdownEvent BEFORE Universe shuts down worlds, so persistent dummies are saved
     * in their actual world and removed before World.stopIndividualWorld drains them to default.
     */
    fun shutdownAllDummies() {
        val cfg = DummyPlayerPlugin.instance.config.get()
        val tasks = mutableListOf<CompletableFuture<Void>>()
        dummies.values.toList().forEach { dummyRef ->
            val uuid = dummyRef.uuid
            val ref = dummyRef.reference
            if (ref == null || !ref.isValid) {
                dummies.remove(uuid)
                holders.remove(uuid)
                return@forEach
            }
            val store = ref.store
            val world = store.externalData.world
            val doneFuture = CompletableFuture<Void>()
            val task = Runnable {
                try {
                    if (ref.isValid) {
                        val dummyComp = store.getComponent(ref, DummyPlayerComponent.getComponentType())
                        var saveFuture: CompletableFuture<Void>? = null
                        if (dummyComp != null && dummyComp.isPersistent) {
                            val npcType = NPCComponent.getComponentType()
                            val npcComp = if (npcType != null) store.getComponent(ref, npcType) else null
                            val roleName = npcComp?.roleName?.takeIf { it.isNotBlank() }
                                ?: cfg?.resolvedDefaultRole()
                                ?: DummyPlayerConfig.DEFAULT_ROLE
                            saveFuture = persistDummyState(ref, store, world, dummyRef.username, dummyComp.simulatedPingMs, roleName)
                        }
                        DummyUIProxyService.unbindDummy(uuid)
                        DummyHealthHudService.onDummyRemoved(uuid)
                        dummies.remove(uuid)
                        holders.remove(uuid)
                        try {
                            dummyRef.removeFromStore()
                        } catch (_: Exception) {
                        }
                        try {
                            world.untrackPlayerRef(dummyRef)
                        } catch (_: Exception) {
                        }
                        if (saveFuture != null) {
                            saveFuture.whenComplete { _, _ -> doneFuture.complete(null) }
                            return@Runnable
                        }
                    }
                    doneFuture.complete(null)
                } catch (_: Throwable) {
                    doneFuture.complete(null)
                }
            }
            if (world.isInThread) {
                task.run()
            } else if (world.isAlive) {
                try {
                    world.execute(task)
                } catch (_: Exception) {
                    doneFuture.complete(null)
                }
            } else {
                doneFuture.complete(null)
            }
            tasks.add(doneFuture)
        }
        if (tasks.isNotEmpty()) {
            try {
                CompletableFuture.allOf(*tasks.toTypedArray()).get(5, TimeUnit.SECONDS)
            } catch (_: Exception) {
            }
        }
    }

    fun restorePersistentDummies() {
        val cfg = DummyPlayerPlugin.instance.config.get() ?: return
        val records = cfg.getPersistentRecords()
        if (records.isEmpty()) return

        println("[DummyPlayer] Restoring ${records.size} persistent dummy player(s)...")
        records.forEach { record ->
            restorePersistentDummy(record)
        }
    }

    private fun restorePersistentDummy(record: DummyPlayerConfig.PersistentDummyRecord) {
        val username = record.username
        val uuid = getDummyUUID(username)
        val existing = getDummy(uuid)
        if (existing != null && existing.isValid) return

        Universe.get().playerStorage.load(uuid).thenCompose { loadedHolder ->
            val savedPlayer = loadedHolder.getComponent(Player.getComponentType())
            val savedDummy = loadedHolder.getComponent(DummyPlayerComponent.getComponentType())
            val savedTransform = loadedHolder.getComponent(TransformComponent.getComponentType())
            val npcType = NPCComponent.getComponentType()
            val savedNpc = if (npcType != null) loadedHolder.getComponent(npcType) else null

            val savedWorldName = savedPlayer?.playerConfigData?.world
            val targetWorld = record.worldName?.takeIf { it.isNotBlank() }?.let { Universe.get().getWorld(it) }
                ?: savedWorldName?.takeIf { it.isNotBlank() }?.let { Universe.get().getWorld(it) }
                ?: Universe.get().defaultWorld

            if (targetWorld == null) {
                return@thenCompose CompletableFuture.completedFuture(
                    DummyValidationResult.Failure("No loaded world available for persistent dummy '$username'")
                )
            }

            val roleName = savedNpc?.roleName?.takeIf { it.isNotBlank() }
                ?: record.roleName.ifBlank { DummyPlayerConfig.DEFAULT_ROLE }
            val ping = if (savedDummy != null && savedDummy.simulatedPingMs > 0L) savedDummy.simulatedPingMs else record.ping

            val skinFuture: CompletableFuture<PlayerSkin> = deserializeSkin(savedDummy?.savedSkinJson)?.let {
                CompletableFuture.completedFuture(Utilities.ensureValidSkin(it))
            } ?: Utilities.getSkin(username).thenApply { Utilities.ensureValidSkin(it) }

            skinFuture.thenCompose { resolvedSkin ->
                val resultFuture = CompletableFuture<DummyValidationResult>()
                val hasExistingData = savedPlayer != null && savedTransform != null
                if (!hasExistingData) {
                    val spawnFuture = targetWorld.worldConfig.spawnProvider
                        ?.getSpawnPointAsync(targetWorld, uuid)
                        ?: CompletableFuture.completedFuture(Transform(Vector3d(0.0, 80.0, 0.0), Rotation3f(0f, 0f, 0f)))
                    return@thenCompose spawnFuture.thenCompose { fallbackTransform ->
                        val spawnPos = Vector3d(
                            fallbackTransform.position.x,
                            fallbackTransform.position.y - 1.0,
                            fallbackTransform.position.z
                        )
                        val innerFuture = CompletableFuture<DummyValidationResult>()
                        targetWorld.execute {
                            spawnDummy(
                                world = targetWorld,
                                store = targetWorld.entityStore.store,
                                ref = null,
                                username = username,
                                ping = ping,
                                position = spawnPos,
                                rotation = fallbackTransform.rotation,
                                skin = resolvedSkin,
                                roleName = roleName,
                                immune = savedDummy?.isImmune ?: false,
                                persistent = true
                            ).whenComplete { res, err ->
                                if (err != null) innerFuture.completeExceptionally(err)
                                else innerFuture.complete(res)
                            }
                        }
                        innerFuture
                    }
                }
                targetWorld.execute {
                    try {

                        val channelConnection = DummyChannelConnection()
                        val protocolVersion = ProtocolVersion(ProtocolSettings.PROTOCOL_VERSION)
                        val authentication = PlayerAuthentication(uuid, username)
                        val dummyHandler = DummyPacketHandler(channelConnection, protocolVersion, authentication, ping)
                        for (nc in NetworkChannel.VALUES) {
                            dummyHandler.setChannel(nc, channelConnection)
                        }
                        val connectSetup = DummyPlayerEvent.setupConnect(dummyHandler, username, uuid, authentication)
                        if (connectSetup != null && connectSetup.isCancelled) {
                            resultFuture.complete(
                                DummyValidationResult.ConnectionDenied(connectSetup.reason.rawText ?: "Connection rejected.")
                            )
                            return@execute
                        }

                        loadedHolder.tryRemoveComponent(DeathComponent.getComponentType())
                        loadedHolder.tryRemoveComponent(DummyRespawnTimerComponent.getComponentType())

                        val chunkTracker = ChunkTracker()
                        val dummyRef = PlayerRef(loadedHolder, uuid, username, "en_US", dummyHandler, chunkTracker)
                        chunkTracker.setDefaultMaxSectionsPerSecond(dummyRef)

                        loadedHolder.putComponent(PlayerRef.getComponentType(), dummyRef)
                        loadedHolder.putComponent(ChunkTracker.getComponentType(), chunkTracker)
                        loadedHolder.putComponent(UUIDComponent.getComponentType(), UUIDComponent(uuid))
                        loadedHolder.ensureComponent(PositionDataComponent.getComponentType())
                        loadedHolder.ensureComponent(MovementAudioComponent.getComponentType())

                        val perWorldLast = savedPlayer.playerConfigData.getPerWorldData(targetWorld.name).lastPosition
                        val usePerWorldPos = savedWorldName != null &&
                            !savedWorldName.equals(targetWorld.name, ignoreCase = true) &&
                            perWorldLast != null
                        val spawnRot = if (usePerWorldPos) {
                            Rotation3f(perWorldLast.rotation.x, perWorldLast.rotation.y, perWorldLast.rotation.z)
                        } else {
                            Rotation3f(savedTransform.rotation.x, savedTransform.rotation.y, savedTransform.rotation.z)
                        }
                        val spawnPos = if (usePerWorldPos) {
                            Vector3d(perWorldLast.position.x, perWorldLast.position.y, perWorldLast.position.z)
                        } else {
                            Vector3d(savedTransform.position.x, savedTransform.position.y, savedTransform.position.z)
                        }
                        loadedHolder.putComponent(TransformComponent.getComponentType(), TransformComponent(spawnPos, spawnRot))
                        loadedHolder.putComponent(HeadRotation.getComponentType(), HeadRotation(spawnRot))

                        val playerComponent = loadedHolder.ensureAndGetComponent(Player.getComponentType())
                        playerComponent.init(uuid, dummyRef)
                        playerComponent.playerConfigData.cleanup(Universe.get())
                        playerComponent.playerConfigData.setWorld(targetWorld.name)
                        playerComponent.clientViewRadius = 4 * 32

                        val safeSkin = Utilities.ensureValidSkin(resolvedSkin)
                        loadedHolder.putComponent(PlayerSkinComponent.getComponentType(), PlayerSkinComponent(safeSkin))
                        val dummyModel = CosmeticsModule.get().createModel(safeSkin)
                            ?: CosmeticsModule.get().createRandomModel(Random())
                        if (dummyModel != null) {
                            loadedHolder.putComponent(ModelComponent.getComponentType(), ModelComponent(dummyModel))
                            dummyModel.boundingBox?.let {
                                loadedHolder.putComponent(BoundingBox.getComponentType(), BoundingBox(it))
                            }
                        }

                        loadedHolder.putComponent(Nameplate.getComponentType(), Nameplate(username))
                        loadedHolder.putComponent(DisplayNameComponent.getComponentType(), DisplayNameComponent(Message.raw(username)))
                        loadedHolder.putComponent(PersistentDisplayName.getComponentType(), PersistentDisplayName(Message.raw(username)))

                        val dummyComp = loadedHolder.ensureAndGetComponent(DummyPlayerComponent.getComponentType())
                        dummyComp.isPersistent = true
                        dummyComp.simulatedPingMs = ping
                        if (dummyComp.savedSkinJson == null) {
                            dummyComp.savedSkinJson = serializeSkin(safeSkin)
                        }

                        val builtNpc = createNPCEntity(loadedHolder, spawnPos, spawnRot, targetWorld, roleName)
                        val appearanceName = builtNpc?.role?.appearanceName
                        if (appearanceName != null && !appearanceName.equals("Player", ignoreCase = true)) {
                            val roleModelAsset = ModelAsset.getAssetMap().getAsset(appearanceName)
                            if (roleModelAsset != null) {
                                val scaledModel = Model.createScaledModel(roleModelAsset, 1.0f)
                                loadedHolder.putComponent(ModelComponent.getComponentType(), ModelComponent(scaledModel))
                                scaledModel.boundingBox?.let {
                                    loadedHolder.putComponent(BoundingBox.getComponentType(), BoundingBox(it))
                                }
                            }
                        }

                        dummyHandler.playerRef = dummyRef
                        val entityViewer = EntityTrackerSystems.EntityViewer(playerComponent.viewRadius * 32, dummyHandler)
                        loadedHolder.putComponent(EntityTrackerSystems.EntityViewer.getComponentType(), entityViewer)
                        loadedHolder.putComponent(
                            InteractionModule.get().interactionManagerComponent,
                            InteractionManager(null, NPCInteractionSimulationHandler())
                        )

                        val addFuture = targetWorld.addPlayer(dummyRef, Transform(spawnPos, spawnRot))
                        if (addFuture == null) {
                            resultFuture.complete(DummyValidationResult.Failure("Failed to add restored dummy to world"))
                            return@execute
                        }
                        addFuture.whenComplete { addedRef, addErr ->
                            if (addErr != null) {
                                resultFuture.completeExceptionally(addErr)
                            } else if (addedRef != null && addedRef.isValid) {
                                dummies[uuid] = dummyRef
                                holders[uuid] = loadedHolder
                                tabListAddPlayer(targetWorld, uuid, username)
                                resultFuture.complete(DummyValidationResult.Success(dummyRef, dummyRef))
                            } else {
                                resultFuture.complete(DummyValidationResult.Failure("Invalid restored dummy reference"))
                            }
                        }
                        DummyPlayerEvent.connect(loadedHolder, dummyRef, targetWorld)
                    } catch (e: Exception) {
                        resultFuture.completeExceptionally(e)
                    }
                }
                resultFuture
            }
        }.exceptionally { ex ->
            println("[DummyPlayer] Failed to restore persistent dummy '${record.username}': ${ex.message}")
            DummyValidationResult.Failure(ex.message ?: "Restore error", ex)
        }
    }

    private fun serializeSkin(skin: PlayerSkin?): String? {
        if (skin == null) return null
        return try {
            gson.toJson(skin)
        } catch (_: Exception) {
            null
        }
    }

    private fun deserializeSkin(json: String?): PlayerSkin? {
        if (json.isNullOrBlank()) return null
        return try {
            gson.fromJson(json, PlayerSkin::class.java)
        } catch (_: Exception) {
            null
        }
    }

    fun getHighestDummySuffixAndName(baseName: String): Pair<Int, String> {
        val allNames = getDummyNames()
        var maxSuffix = 0
        var lastDummyName = baseName

        for (existingName in allNames) {
            if (existingName == baseName) {
                if (maxSuffix == 0) maxSuffix = 1
            } else if (existingName.startsWith("${baseName}_")) {
                val suffixStr = existingName.substringAfter("${baseName}_")
                val suffixInt = suffixStr.toIntOrNull()
                if (suffixInt != null && suffixInt > maxSuffix) {
                    maxSuffix = suffixInt
                    lastDummyName = existingName
                }
            }
        }
        return Pair(maxSuffix, lastDummyName)
    }

    internal fun createNPCEntity(
        holder: Holder<EntityStore>,
        position: Vector3d? = null,
        rotation: Rotation3fc? = null,
        world: World? = null,
        roleName: String = DummyPlayerConfig.DEFAULT_ROLE
    ): NPCComponent? {
        val npcEntity = NPCComponent()
        val resolvedRole = roleName.ifBlank { DummyPlayerConfig.DEFAULT_ROLE }
        var roleIndex = NPCPlugin.get().getIndex(resolvedRole)
        var effectiveRoleName = resolvedRole
        if (roleIndex < 0 && resolvedRole != DummyPlayerConfig.DEFAULT_ROLE) {
            println("[DummyPlayer] WARNING: Role '$resolvedRole' not found, falling back to '${DummyPlayerConfig.DEFAULT_ROLE}'.")
            effectiveRoleName = DummyPlayerConfig.DEFAULT_ROLE
            roleIndex = NPCPlugin.get().getIndex(effectiveRoleName)
        }

        npcEntity.roleName = effectiveRoleName
        npcEntity.roleIndex = roleIndex

        if (npcEntity.roleIndex < 0) {
            println("[DummyPlayer] ERROR: Role '$effectiveRoleName' is missing or failed to load. Check JSON syntax.")
            return null
        }

        // Register on the holder BEFORE buildRole so MotionControllerBase can find it
        holder.putComponent(NPCComponent.getComponentType()!!, npcEntity)

        if (world != null) {
            val worldTime = world.entityStore.store.getResource(WorldTimeResource.getResourceType())
            npcEntity.spawnInstant = worldTime.gameTime
        }

        if (position != null && rotation != null) {
            npcEntity.saveLeashInformation(position, rotation)
        }

        val plugin = NPCPlugin.get()
        val builderInfo = plugin.prepareRoleBuilderInfo(npcEntity.roleIndex)

        @Suppress("UNCHECKED_CAST")
        val roleBuilder = builderInfo.builder as Builder<Role>

        val executionContext = ExecutionContext()
        val roleStats = RoleStats()

        val builderSupport = BuilderSupport(
            plugin.builderManager,
            npcEntity,
            holder,
            executionContext,
            roleBuilder,
            roleStats
        )

        val role = NPCPlugin.buildRole(holder, roleBuilder, builderInfo, builderSupport, roleIndex)
        npcEntity.role = role
        if (world != null) {
            role.spawned(holder, npcEntity, world.entityStore.store)
        }
        return npcEntity
    }

    private fun setupHolderComponents(
        holder: Holder<EntityStore>,
        dummyRef: PlayerRef,
        chunkTracker: ChunkTracker,
        uuid: UUID,
        skin: PlayerSkin,
        dummyHandler: DummyPacketHandler,
        username: String,
        spawnPos: Vector3d,
        spawnRot: Rotation3f,
        world: World,
        roleName: String,
        ping: Long,
        immune: Boolean,
        persistent: Boolean
    ) {
        // Core Reference & Tracking
        chunkTracker.setDefaultMaxSectionsPerSecond(dummyRef)
        holder.putComponent(PlayerRef.getComponentType(), dummyRef)
        holder.putComponent(ChunkTracker.getComponentType(), chunkTracker)
        holder.putComponent(UUIDComponent.getComponentType(), UUIDComponent(uuid))

        //  Position & Movement
        holder.addComponent(TransformComponent.getComponentType(), TransformComponent(spawnPos, spawnRot))
        holder.ensureComponent(PositionDataComponent.getComponentType())
        holder.ensureComponent(MovementAudioComponent.getComponentType())

        // Player Identity
        holder.addComponent(HeadRotation.getComponentType(), HeadRotation(spawnRot))
        val playerComponent = holder.ensureAndGetComponent(Player.getComponentType())
        playerComponent.init(uuid, dummyRef)
        playerComponent.playerConfigData.cleanup(Universe.get())

        // Set View Radius
        val viewRadiusChunks = 4
        playerComponent.clientViewRadius = viewRadiusChunks * 32

        // Visuals (Skin, Model, Name)
        val safeSkin = Utilities.ensureValidSkin(skin)
        val dummyModel = CosmeticsModule.get().createModel(safeSkin)
            ?: CosmeticsModule.get().createRandomModel(Random())
        holder.putComponent(PlayerSkinComponent.getComponentType(), PlayerSkinComponent(safeSkin))
        if (dummyModel != null) {
            holder.putComponent(ModelComponent.getComponentType(), ModelComponent(dummyModel))
            dummyModel.boundingBox?.let { holder.putComponent(BoundingBox.getComponentType(), BoundingBox(it)) }
        }
        holder.putComponent(Nameplate.getComponentType(), Nameplate(username))
        holder.putComponent(DisplayNameComponent.getComponentType(), DisplayNameComponent(Message.raw(username)))
        holder.putComponent(PersistentDisplayName.getComponentType(), PersistentDisplayName(Message.raw(username)))

        // NPC Specifics
        val dummyComp = DummyPlayerComponent().apply {
            isImmune = immune
            isPersistent = persistent
            savedSkinJson = serializeSkin(safeSkin)
            simulatedPingMs = ping
        }
        holder.putComponent(DummyPlayerComponent.getComponentType(), dummyComp)
        val npcEntity = createNPCEntity(holder, spawnPos, spawnRot, world, roleName)
        if (npcEntity == null) {
            println("[DummyPlayer] WARNING: Spawning dummy without NPC AI components because role failed to load.")
        } else {
            val appearanceName = npcEntity.role?.appearanceName
            if (appearanceName != null && !appearanceName.equals("Player", ignoreCase = true)) {
                val roleModelAsset = ModelAsset.getAssetMap().getAsset(appearanceName)
                if (roleModelAsset != null) {
                    val scaledModel = Model.createScaledModel(roleModelAsset, 1.0f)
                    holder.putComponent(ModelComponent.getComponentType(), ModelComponent(scaledModel))
                    scaledModel.boundingBox?.let {
                        holder.putComponent(BoundingBox.getComponentType(), BoundingBox(it))
                    }
                }
            }
        }


        // Network / Viewer
        dummyHandler.playerRef = dummyRef
        val entityViewer = EntityTrackerSystems.EntityViewer(playerComponent.viewRadius * 32, dummyHandler)
        holder.addComponent(EntityTrackerSystems.EntityViewer.getComponentType(), entityViewer)
        holder.addComponent(
            InteractionModule.get().interactionManagerComponent,
            InteractionManager(null, NPCInteractionSimulationHandler())
        )
    }

    // Sends packet to update Tab List & Map Player List
    private fun createListEntry(uuid: UUID, name: String, worldUuid: UUID?): ServerPlayerListPlayer {
        return ServerPlayerListPlayer(uuid, name, worldUuid, 0, false, null, null)
    }

    private fun tabListAddPlayer(world: World, uuid: UUID, name: String) {
        val addPacket = AddToServerPlayerList(arrayOf(createListEntry(uuid, name, world.worldConfig.uuid)))
        Universe.get().players.forEach { p ->
            if (p.packetHandler !is DummyPacketHandler && !p.hiddenPlayersManager.isPlayerHidden(uuid)) {
                p.packetHandler.writeNoCache(addPacket)
            }
        }
    }

    private fun tabListRemovePlayer(world: World?, uuid: UUID) {
        val removePacket = RemoveFromServerPlayerList(arrayOf(uuid))
        Universe.get().players.forEach { p ->
            if (p.packetHandler !is DummyPacketHandler) {
                p.packetHandler.writeNoCache(removePacket)
            }
        }
    }

    /**
     * Re-sends all active dummy entries to a newly connected/ready player so dummies appear
     * in both the Tab List and the World Map player list after rejoining.
     */
    fun syncTabListForPlayer(viewerRef: PlayerRef) {
        if (viewerRef.packetHandler is DummyPacketHandler) return
        val entries = dummies.values
            .filter { it.isValid && !viewerRef.hiddenPlayersManager.isPlayerHidden(it.uuid) }
            .map { dummy ->
                val worldUuid = dummy.worldUuid ?: dummy.reference?.store?.externalData?.world?.worldConfig?.uuid
                createListEntry(dummy.uuid, dummy.username, worldUuid)
            }
            .toTypedArray()

        if (entries.isNotEmpty()) {
            viewerRef.packetHandler.writeNoCache(AddToServerPlayerList(entries))
        }
    }

    // ===========================================================================================
    // VOICE
    // ===========================================================================================

    fun sendAudioChunkToPlayer(
        dummyName: String,
        listener: PlayerRef,
        opusChunk: ByteArray,
        sequenceId: Short
    ) {
        val dummyRef = getDummy(dummyName) ?: return
        val entity = dummyRef.reference ?: return

        if (!entity.isValid) return
        val transform = entity.store.getComponent(entity, TransformComponent.getComponentType()) ?: return

        val voiceChannel = listener.packetHandler.getChannel(StreamType.Voice)
        if (voiceChannel == null || !voiceChannel.isActive) return

        val packet = RelayedVoiceData().apply {
            speakerId = dummyRef.uuid
            entityId = entity.index
            sequenceNumber = sequenceId
            timestamp = System.currentTimeMillis().toInt()

            speakerPosition = Position(
                transform.position.x,
                transform.position.y,
                transform.position.z
            )

            speakerIsUnderwater = false
            opusData = opusChunk
        }

        voiceChannel.writeAndFlush(packet)
    }
}