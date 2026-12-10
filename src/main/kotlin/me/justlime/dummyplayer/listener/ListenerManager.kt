package me.justlime.dummyplayer.listener

import com.hypixel.hytale.component.ArchetypeChunk
import com.hypixel.hytale.component.CommandBuffer
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.component.query.Query
import com.hypixel.hytale.component.system.EntityEventSystem
import com.hypixel.hytale.event.EventPriority
import com.hypixel.hytale.protocol.ToClientPacket
import com.hypixel.hytale.protocol.packets.interface_.CustomPageEvent
import com.hypixel.hytale.protocol.packets.player.ClientMovement
import com.hypixel.hytale.protocol.packets.window.CloseWindow
import com.hypixel.hytale.protocol.packets.window.SendWindowAction
import com.hypixel.hytale.server.core.event.events.ecs.CraftRecipeEvent
import com.hypixel.hytale.server.core.event.events.ecs.UseBlockEvent
import com.hypixel.hytale.server.core.event.events.player.*
import com.hypixel.hytale.server.core.io.adapter.PacketAdapters
import com.hypixel.hytale.server.core.io.adapter.PacketFilter
import com.hypixel.hytale.server.core.io.adapter.PacketWatcher
import com.hypixel.hytale.server.core.io.handlers.game.GamePacketHandler
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.DummyPlayerPlugin
import me.justlime.dummyplayer.component.DummyPlayerComponent
import me.justlime.dummyplayer.network.DummyPacketHandler
import me.justlime.dummyplayer.service.DummyControllerService
import me.justlime.dummyplayer.service.DummyInputQueue
import me.justlime.dummyplayer.service.DummyPlayerService
import me.justlime.dummyplayer.service.DummyHealthHudService
import me.justlime.dummyplayer.service.DummyUIProxyService
import me.justlime.dummyplayer.ui.UIManager

class ListenerManager(val plugin: DummyPlayerPlugin) {

    fun eventTest() {

//        ✔ -> Worked for Dummy ‼
//        ✖ -> Not worked for dummy only
//        ✖‼ -> Not worked for both Player and Dummy
//        ‼ -> Not Tested Yet

        // PlayerSetupConnectEvent (Auth) ✔
        plugin.eventRegistry.register(PlayerSetupConnectEvent::class.java) { event ->
            if (event.packetHandler is DummyPacketHandler) {
                println("[DummyEvent] PlayerSetupConnect: ${event.username} (UUID: ${event.uuid})")
            }
        }

        //  PlayerConnectEvent (World Selection) ✔
        plugin.eventRegistry.register(PlayerConnectEvent::class.java) { event ->
            if (event.playerRef.packetHandler is DummyPacketHandler) {
                println("[DummyEvent] PlayerConnect: ${event.playerRef.username} -> World: ${event.world?.name}")
            }
        }

        // AddPlayerToWorldEvent (Spawning) ✖‼
        plugin.eventRegistry.register(AddPlayerToWorldEvent::class.java) { event ->
            println("[DummyEvent] AddPlayerToWorld: ${event.world}added to ${event.world.name}")
        }

        // PlayerReadyEvent (Post-Spawn) ✖
        plugin.eventRegistry.register(PlayerReadyEvent::class.java) { event ->
            val ref = resolvePlayerRef(event.playerRef) ?: return@register
            if (ref.packetHandler is DummyPacketHandler) {
                println("[DummyEvent] PlayerReady: ${ref.username} is ready.")
                return@register
            }
            println("[PlayerEvent] PlayerReady: ${ref.username} is ready.")
        }

        // PlayerChatEvent ✔
        plugin.eventRegistry.register(PlayerChatEvent::class.java) { event ->
            if (event.sender.packetHandler is DummyPacketHandler) {
                println("[DummyEvent] PlayerChat: ${event.sender.username} says: '${event.content}'")
            }
        }

        // UseBlockEvent.Post (replaces deprecated PlayerInteractEvent)
        plugin.entityStoreRegistry.registerSystem(object : EntityEventSystem<EntityStore, UseBlockEvent.Post>(UseBlockEvent.Post::class.java) {
            private val query = Query.and(DummyPlayerComponent.getComponentType(), PlayerRef.getComponentType())
            override fun getQuery(): Query<EntityStore> = query
            override fun handle(
                index: Int,
                archetypeChunk: ArchetypeChunk<EntityStore>,
                store: Store<EntityStore>,
                commandBuffer: CommandBuffer<EntityStore>,
                event: UseBlockEvent.Post
            ) {
                val playerRef = archetypeChunk.getComponent(index, PlayerRef.getComponentType()) ?: return
                if (playerRef.packetHandler is DummyPacketHandler) {
                    println("[DummyEvent] UseBlock: ${playerRef.username} used ${event.blockType.id}.")
                }
            }
        })

        plugin.entityStoreRegistry.registerSystem(object : EntityEventSystem<EntityStore, CraftRecipeEvent.Post>(CraftRecipeEvent.Post::class.java) {
            private val query = Query.and(DummyPlayerComponent.getComponentType(), PlayerRef.getComponentType())
            override fun getQuery(): Query<EntityStore> = query
            override fun handle(
                index: Int,
                archetypeChunk: ArchetypeChunk<EntityStore>,
                store: Store<EntityStore>,
                commandBuffer: CommandBuffer<EntityStore>,
                event: CraftRecipeEvent.Post
            ) {
                val playerRef = archetypeChunk.getComponent(index, PlayerRef.getComponentType()) ?: return
                if (playerRef.packetHandler is DummyPacketHandler) {
                    println("[DummyEvent] CraftRecipe: ${playerRef.username} crafted ${event.craftedRecipe.id}")
                }
            }
        })

        // PlayerMouseButtonEvent (Clicks) ‼
        plugin.eventRegistry.register(PlayerMouseButtonEvent::class.java) { event ->
            val ref = event.playerRefComponent
            if (ref.packetHandler is DummyPacketHandler) {
                println("[DummyEvent] PlayerMouseButton: ${ref.username} clicked button ${event.mouseButton}")
            }
        }

        // PlayerMouseMotionEvent (Looking around) ‼
        plugin.eventRegistry.register(PlayerMouseMotionEvent::class.java) { event ->
            val ref = resolvePlayerRef(event.playerRef) ?: return@register
            if (ref.packetHandler is DummyPacketHandler) {
                println("[DummyEvent] PlayerMouseMotion: ${ref.username} moved mouse.")
            }
        }

        // DrainPlayerFromWorldEvent (Leaving World) ✖
        plugin.eventRegistry.register(DrainPlayerFromWorldEvent::class.java) { event ->
            println("[DummyEvent] DrainPlayerFromWorld: ${event.sourceWorld.name}")
        }

        // PlayerSetupDisconnectEvent (Pre-Disconnect) ‼
        plugin.eventRegistry.register(PlayerSetupDisconnectEvent::class.java) { event ->
            println("[DummyEvent] PlayerSetupDisconnect: ${event.username} handler disconnecting. Reason: ${event.disconnectReason}")
        }

        // PlayerDisconnectEvent (Full Disconnect) ✔
        plugin.eventRegistry.register(PlayerDisconnectEvent::class.java) { event ->
            val uuid = event.playerRef.uuid
            DummyUIProxyService.unbindPlayer(uuid)
            DummyHealthHudService.cleanupViewer(uuid)
            UIManager.cleanup(uuid)
            if (event.playerRef.packetHandler is DummyPacketHandler) {
                DummyHealthHudService.onDummyRemoved(uuid)
                println("[DummyEvent] PlayerDisconnect: ${event.playerRef.username} disconnected. Reason: ${event.disconnectReason}")
            }
        }

        // PlayerRefEvent (Base class for Ref events)
        plugin.eventRegistry.register(PlayerRefEvent::class.java) { event ->
            if (event.playerRef.packetHandler is DummyPacketHandler) {
//                 println("[DummyEvent] Generic PlayerRefEvent: ${event.javaClass.simpleName}")
            }
        }
    }


    fun register() {
        plugin.eventRegistry.registerGlobal(EventPriority.LAST, PlayerChatEvent::class.java) { event ->
            val senderUuid = event.sender.uuid
            val updatedTargets = ArrayList(event.targets)
            var modified = false

            for (dummy in DummyPlayerService.getAllDummies()) {
                if (dummy.isValid &&
                    !dummy.hiddenPlayersManager.isPlayerHidden(senderUuid) &&
                    updatedTargets.none { it.uuid == dummy.uuid }
                ) {
                    updatedTargets.add(dummy)
                    modified = true
                }
            }

            if (modified) {
                event.targets = updatedTargets
            }
        }

        // ServerPlayerListModule only populates real Universe players on connect/ready;
        // resend active dummies afterward so Tab List and Map player list stay populated.
        plugin.eventRegistry.registerGlobal(EventPriority.LAST, PlayerConnectEvent::class.java) { event ->
            val joiningRef = event.playerRef
            if (joiningRef.packetHandler !is DummyPacketHandler) {
                DummyPlayerService.syncTabListForPlayer(joiningRef)
            }
        }

        plugin.eventRegistry.registerGlobal(EventPriority.LAST, PlayerReadyEvent::class.java) { event ->
            val readyRef = resolvePlayerRef(event.playerRef) ?: return@registerGlobal
            if (readyRef.packetHandler !is DummyPacketHandler) {
                DummyPlayerService.syncTabListForPlayer(readyRef)
            }
        }

        PacketAdapters.registerOutbound(PacketWatcher { handler, packet ->
            if (handler is GamePacketHandler && handler !is DummyPacketHandler && packet is ToClientPacket) {
                DummyUIProxyService.handleViewerOutbound(handler.playerRef, packet)
            }
        })

        PacketAdapters.registerInbound(PacketFilter { handler, packet ->
            if (handler !is GamePacketHandler) return@PacketFilter false
            if (handler !is DummyPacketHandler &&
                (packet is CustomPageEvent || packet is SendWindowAction || packet is CloseWindow)
            ) {
                if (DummyUIProxyService.handleViewerInbound(handler.playerRef, packet)) {
                    return@PacketFilter true
                }
            }
            if (packet !is ClientMovement) return@PacketFilter false

            val controller = handler.playerRef
            val dummyUuid = DummyControllerService.getControlledDummy(controller.uuid) ?: return@PacketFilter false

            val states = packet.movementStates?.clone()
            val look = packet.lookOrientation
            DummyInputQueue.queue.add(DummyInputQueue.PendingInput(dummyUuid, states, look))
            return@PacketFilter true
        })
    }

    private fun resolvePlayerRef(entityRef: Ref<EntityStore>): PlayerRef? {
        if (!entityRef.isValid) return null
        val store = entityRef.store
        val world = store.externalData.world
        return if (world.isInThread) {
            store.getComponent(entityRef, PlayerRef.getComponentType())
        } else {
            null
        }
    }
}

