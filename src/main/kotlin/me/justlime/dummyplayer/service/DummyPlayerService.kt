package me.justlime.dummyplayer.service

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
import com.hypixel.hytale.server.core.auth.PlayerAuthentication
import com.hypixel.hytale.server.core.cosmetics.CosmeticsModule
import com.hypixel.hytale.server.core.entity.InteractionManager
import com.hypixel.hytale.server.core.entity.UUIDComponent
import com.hypixel.hytale.server.core.entity.entities.Player
import com.hypixel.hytale.server.core.entity.entities.player.data.PlayerRespawnPointData
import com.hypixel.hytale.server.core.entity.nameplate.Nameplate
import com.hypixel.hytale.server.core.io.ProtocolVersion
import com.hypixel.hytale.server.core.modules.entity.component.*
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
import com.hypixel.hytale.server.npc.entities.NPCEntity
import com.hypixel.hytale.server.npc.interactions.NPCInteractionSimulationHandler
import com.hypixel.hytale.server.npc.role.Role
import com.hypixel.hytale.server.npc.role.support.RoleStats
import com.hypixel.hytale.server.npc.systems.RoleChangeSystem
import com.hypixel.hytale.server.npc.util.expression.ExecutionContext
import me.justlime.dummyplayer.channels.DummyChannelConnection
import me.justlime.dummyplayer.component.DummyPlayerComponent
import me.justlime.dummyplayer.listener.DummyPlayerEvent
import me.justlime.dummyplayer.model.enums.DummyValidationResult
import me.justlime.dummyplayer.network.DummyPacketHandler
import me.justlime.dummyplayer.utilities.Utilities
import org.joml.Vector3d
import org.joml.Vector3i
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap


object DummyPlayerService {

    //    private val cloneCounts = ConcurrentHashMap<String, AtomicInteger>()
    private val dummies = ConcurrentHashMap<UUID, PlayerRef>()
    private val holders = ConcurrentHashMap<UUID, Holder<EntityStore>>()

    // ===========================================================================================
    // SPAWNING
    // ===========================================================================================
    fun spawnDummy(
        world: World,
        store: Store<EntityStore>,
        ref: Ref<EntityStore>,
        username: String,
        ping: Long,
        position: Vector3d,
        rotation: Rotation3f,
        skin: PlayerSkin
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
            holder,
            dummyRef,
            chunkTracker,
            uuid,
            skin,
            dummyHandler,
            username,
            spawnPos,
            spawnRot,
            world
        )

        // Add to World
//        modifyUniversePlayersMap { it[uuid] = dummyRef }
        println("Adding Dummy Player to world")
        val result: CompletableFuture<DummyValidationResult> =
            world.addPlayer(dummyRef, spawnTransform)?.thenApply { ref ->
                if (ref != null && ref.isValid) {
                    dummies[uuid] = dummyRef
                    holders[uuid] = holder
                    tabListAddPlayer(world, uuid, username)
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
        return true
    }

    // ===========================================================================================
    // UTILITIES
    // ===========================================================================================
    fun deleteDummy(username: String): Boolean {
        val uuid = getDummyUUID(username)
        DummyUIProxyService.unbindDummy(uuid)
        val dummyRef = dummies.remove(uuid) ?: return false
        holders.remove(uuid)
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
        val entityComponent = NPCEntity.getComponentType()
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
        world: World? = null
    ): NPCEntity? {
        val npcEntity = NPCEntity()
        val roleName = "Dummy_Player"

        npcEntity.roleName = roleName
        npcEntity.roleIndex = NPCPlugin.get().getIndex(roleName)

        if (npcEntity.roleIndex < 0) {
            println("[DummyPlayer] ERROR: Role '$roleName' is missing or failed to load. Check JSON syntax.")
            return null
        }

        // Register on the holder BEFORE buildRole so MotionControllerBase can find it
        holder.putComponent(NPCEntity.getComponentType()!!, npcEntity)

        if (world != null) {
            val worldTime = world.entityStore.store.getResource(WorldTimeResource.getResourceType())
            npcEntity.spawnInstant = worldTime.gameTime
        }

        if (position != null && rotation != null) {
            npcEntity.saveLeashInformation(position, rotation)
        }

        val plugin = NPCPlugin.get()
        val roleIndex = npcEntity.roleIndex
        val builderInfo = plugin.prepareRoleBuilderInfo(roleIndex)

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
        world: World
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

//        if (playerComponent.inventory == null) {
//            // Look up how Hytale initializes inventories. It usually looks something like this:
//            // playerComponent.inventory = PlayerInventory()
//        }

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
            dummyModel.boundingBox?.let { holder.addComponent(BoundingBox.getComponentType(), BoundingBox(it)) }
        }
        holder.putComponent(Nameplate.getComponentType(), Nameplate(username))
        holder.putComponent(DisplayNameComponent.getComponentType(), DisplayNameComponent(Message.raw(username)))
        holder.putComponent(PersistentDisplayName.getComponentType(), PersistentDisplayName(Message.raw(username)))
//        holder.putComponent(Entit)
        // NPC Specifics
        holder.addComponent(DummyPlayerComponent.getComponentType(), DummyPlayerComponent())
        val npcEntity = createNPCEntity(holder, spawnPos, spawnRot, world)
        if (npcEntity == null) {
            println("[DummyPlayer] WARNING: Spawning dummy without NPC AI components because role failed to load.")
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
        return ServerPlayerListPlayer(uuid, name, worldUuid, 0, false, null)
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