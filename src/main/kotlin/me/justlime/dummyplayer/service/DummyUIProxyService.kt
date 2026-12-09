package me.justlime.dummyplayer.service

import com.hypixel.hytale.protocol.ToClientPacket
import com.hypixel.hytale.protocol.ToServerPacket
import com.hypixel.hytale.protocol.packets.interface_.CustomPage
import com.hypixel.hytale.protocol.packets.interface_.CustomPageEvent
import com.hypixel.hytale.protocol.packets.interface_.CustomPageEventType
import com.hypixel.hytale.protocol.packets.interface_.Page
import com.hypixel.hytale.protocol.packets.interface_.SetPage
import com.hypixel.hytale.protocol.packets.window.CloseWindow
import com.hypixel.hytale.protocol.packets.window.OpenWindow
import com.hypixel.hytale.protocol.packets.window.SendWindowAction
import com.hypixel.hytale.protocol.packets.window.UpdateWindow
import com.hypixel.hytale.server.core.entity.entities.Player
import com.hypixel.hytale.server.core.entity.entities.player.pages.PageManager
import com.hypixel.hytale.server.core.entity.entities.player.pages.RespawnPage
import com.hypixel.hytale.server.core.entity.entities.player.windows.ValidatedWindow
import com.hypixel.hytale.server.core.universe.PlayerRef
import me.justlime.dummyplayer.network.DummyPacketHandler
import me.justlime.dummyplayer.ui.UIManager
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Forwards custom UI pages and windows opened on a dummy player to the real player
 * running a command on that dummy's behalf, and routes UI interactions/dismissals back
 * to the dummy's PageManager / WindowManager.
 */
object DummyUIProxyService {
    private const val PENDING_BINDING_TTL_MS = 15_000L

    private data class PendingBinding(val viewerRef: PlayerRef, val createdAtMs: Long)

    private class ProxySession(
        val dummyRef: PlayerRef,
        val viewerRef: PlayerRef,
        @Volatile var closingOnAck: Boolean = false,
        @Volatile var initialDispatched: Boolean = false
    ) {
        val openWindowIds: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    }

    private val pendingBindings = ConcurrentHashMap<UUID, PendingBinding>()
    private val activeByDummy = ConcurrentHashMap<UUID, ProxySession>()
    private val activeByViewer = ConcurrentHashMap<UUID, ProxySession>()
    private val isForwardingOutbound = ThreadLocal.withInitial { false }

    private val openWindowIdField = OpenWindow::class.java.getField("id")
    private val closeWindowIdField = CloseWindow::class.java.getField("id")
    private val sendWindowActionIdField = SendWindowAction::class.java.getField("id")
    private val requiredAcksField = PageManager::class.java.getDeclaredField("customPageRequiredAcknowledgments").apply {
        isAccessible = true
    }
    private val legacyCustomPageField = PageManager::class.java.getDeclaredField("legacyCustomPage").apply {
        isAccessible = true
    }

    /**
     * Associates [viewerRef] as the player about to receive any UI opened for [dummyRef]
     * by a command executed on its behalf.
     */
    fun bindCommandViewer(dummyRef: PlayerRef, viewerRef: PlayerRef) {
        if (viewerRef.packetHandler is DummyPacketHandler) return
        pendingBindings[dummyRef.uuid] = PendingBinding(viewerRef, System.currentTimeMillis())
    }

    /**
     * Called when a real player's own server-side PageManager sends a non-forwarded
     * [CustomPage] or [SetPage]. If they were viewing a proxied dummy UI, unbinds the
     * proxy immediately so the player's own page updates and acknowledgements do not
     * collide with the dummy's PageManager.
     */
    fun handleViewerOutbound(viewerRef: PlayerRef?, packet: ToClientPacket) {
        if (isForwardingOutbound.get()) return
        if (viewerRef == null || viewerRef.packetHandler is DummyPacketHandler) return
        if (packet !is CustomPage && packet !is SetPage) return

        val session = activeByViewer[viewerRef.uuid] ?: return
        // Ignore incremental updates from a closing page (e.g. DummyManagerPage clearing
        // its input box) racing just before the new dummy UI's initial packet is dispatched.
        if (!session.initialDispatched && packet is CustomPage && !packet.isInitial) {
            return
        }

        unbindSession(session, resetDummy = true)
    }

    /**
     * Handles UI packets sent to a dummy's [DummyPacketHandler], forwarding them to the
     * bound real viewer if present. Returns true if the packet was UI-related.
     */
    fun handleDummyOutbound(dummyRef: PlayerRef?, packet: ToClientPacket): Boolean {
        if (dummyRef == null) return false
        val isUiPacket = packet is CustomPage ||
            packet is SetPage ||
            packet is OpenWindow ||
            packet is UpdateWindow ||
            packet is CloseWindow
        if (!isUiPacket) return false

        if (packet is CustomPage && packet.key == RespawnPage::class.java.name) {
            // Do not forward the vanilla death screen to viewers and do not invoke RespawnPage.onDismiss(),
            // which would immediately call DeathComponent.respawn() and bypass DummyRespawnTickingSystem.
            activeByDummy[dummyRef.uuid]?.let { existing ->
                unbindSession(existing, resetDummy = false)
                closeViewerPage(existing.viewerRef)
            }
            resetDummyUiState(dummyRef)
            return true
        }

        val session = resolveOrActivateSession(dummyRef, packet)
        if (session == null) {
            if (packet is CustomPage || packet is SetPage) {
                resetDummyUiState(dummyRef)
            }
            return true
        }
        val viewerRef = session.viewerRef
        val viewerEntityRef = viewerRef.reference
        if (!viewerRef.isValid || viewerEntityRef == null || !viewerEntityRef.isValid) {
            unbindSession(session, resetDummy = true)
            return true
        }

        when (packet) {
            is CustomPage -> {
                if (packet.isInitial) {
                    clampDummyInitialAcks(dummyRef)
                }
                val cloned = packet.clone()
                val viewerWorld = viewerEntityRef.store.externalData.world
                viewerWorld.execute {
                    if (!viewerEntityRef.isValid || activeByViewer[viewerRef.uuid] !== session) {
                        return@execute
                    }
                    if (cloned.isInitial) {
                        val viewerPlayer = viewerEntityRef.store.getComponent(viewerEntityRef, Player.getComponentType())
                        viewerPlayer?.pageManager?.let { pm ->
                            pm.resetPages(viewerRef)
                            pm.clearLegacyCustomPageAcknowledgements()
                        }
                        UIManager.cleanup(viewerRef.uuid)
                        session.initialDispatched = true
                    }
                    sendForwardedPacket(viewerRef, cloned, noCache = false)
                }
            }

            is SetPage -> {
                val cloned = packet.clone()
                if (cloned.page == Page.None) {
                    session.closingOnAck = true
                }
                val viewerWorld = viewerEntityRef.store.externalData.world
                viewerWorld.execute {
                    if (!viewerEntityRef.isValid || activeByViewer[viewerRef.uuid] !== session) return@execute
                    if (cloned.page != Page.None) {
                        session.initialDispatched = true
                    }
                    sendForwardedPacket(viewerRef, cloned, noCache = true)
                }
            }

            is OpenWindow -> {
                val windowId = openWindowIdField.getInt(packet)
                session.openWindowIds.add(windowId)
                val cloned = packet.clone()
                val viewerWorld = viewerEntityRef.store.externalData.world
                viewerWorld.execute {
                    if (!viewerEntityRef.isValid || activeByViewer[viewerRef.uuid] !== session) return@execute
                    session.initialDispatched = true
                    sendForwardedPacket(viewerRef, cloned, noCache = true)
                }
            }

            is UpdateWindow -> {
                val cloned = packet.clone()
                val viewerWorld = viewerEntityRef.store.externalData.world
                viewerWorld.execute {
                    if (!viewerEntityRef.isValid || activeByViewer[viewerRef.uuid] !== session) return@execute
                    sendForwardedPacket(viewerRef, cloned, noCache = true)
                }
            }

            is CloseWindow -> {
                val windowId = closeWindowIdField.getInt(packet)
                session.openWindowIds.remove(windowId)
                val cloned = packet.clone()
                val viewerWorld = viewerEntityRef.store.externalData.world
                viewerWorld.execute {
                    if (!viewerEntityRef.isValid || activeByViewer[viewerRef.uuid] !== session) return@execute
                    sendForwardedPacket(viewerRef, cloned, noCache = true)
                }
            }
        }
        return true
    }

    /**
     * Routes incoming UI interaction/window packets from a real player who is currently
     * viewing a dummy's proxied UI back into that dummy's PageManager / WindowManager.
     * Returns true if the packet was consumed by the proxy.
     */
    fun handleViewerInbound(viewerRef: PlayerRef?, packet: ToServerPacket): Boolean {
        if (viewerRef == null || viewerRef.packetHandler is DummyPacketHandler) return false
        val session = activeByViewer[viewerRef.uuid] ?: return false

        val dummyRef = session.dummyRef
        val dummyEntityRef = dummyRef.reference
        if (!dummyRef.isValid || dummyEntityRef == null || !dummyEntityRef.isValid) {
            unbindSession(session, resetDummy = false)
            return false
        }

        return when (packet) {
            is CustomPageEvent -> {
                val cloned = packet.clone()
                val closingViaDismiss = cloned.type == CustomPageEventType.Dismiss
                val closingViaAck = session.closingOnAck && cloned.type == CustomPageEventType.Acknowledge
                val trackedWindowIds = if (closingViaDismiss || closingViaAck) {
                    session.openWindowIds.toList()
                } else {
                    emptyList()
                }
                val dummyStore = dummyEntityRef.store
                val dummyWorld = dummyStore.externalData.world
                dummyWorld.execute {
                    if (!dummyEntityRef.isValid) {
                        unbindSession(session, resetDummy = false)
                        return@execute
                    }
                    val dummyPlayer = dummyStore.getComponent(dummyEntityRef, Player.getComponentType())
                    val pageManager = dummyPlayer?.pageManager ?: return@execute
                    val ackCounter = requiredAcksField.get(pageManager) as AtomicInteger
                    val pendingBefore = ackCounter.get()
                    if (cloned.type == CustomPageEventType.Acknowledge && pendingBefore <= 0) {
                        return@execute
                    }
                    pageManager.handleLegacyCustomPageEvent(dummyEntityRef, dummyStore, cloned)
                    if (closingViaDismiss) {
                        pageManager.clearLegacyCustomPageAcknowledgements()
                    }
                    for (windowId in trackedWindowIds) {
                        dummyPlayer.windowManager.getWindow(windowId) ?: continue
                        dummyPlayer.windowManager.closeWindow(dummyEntityRef, windowId, dummyStore)
                    }
                }
                if (closingViaDismiss || closingViaAck) {
                    unbindSession(session, resetDummy = false)
                }
                true
            }

            is SendWindowAction -> {
                val windowId = sendWindowActionIdField.getInt(packet)
                if (!session.openWindowIds.contains(windowId)) return false
                val cloned = packet.clone()
                val dummyStore = dummyEntityRef.store
                val dummyWorld = dummyStore.externalData.world
                dummyWorld.execute {
                    if (!dummyEntityRef.isValid) return@execute
                    val dummyPlayer = dummyStore.getComponent(dummyEntityRef, Player.getComponentType()) ?: return@execute
                    val window = dummyPlayer.windowManager.getWindow(windowId) ?: return@execute
                    if (window is ValidatedWindow && !window.validate(dummyEntityRef, dummyStore)) {
                        window.close(dummyEntityRef, dummyStore)
                        return@execute
                    }
                    window.handleAction(dummyEntityRef, dummyStore, cloned.action)
                }
                true
            }

            is CloseWindow -> {
                val windowId = closeWindowIdField.getInt(packet)
                if (!session.openWindowIds.remove(windowId)) return false
                val dummyStore = dummyEntityRef.store
                val dummyWorld = dummyStore.externalData.world
                dummyWorld.execute {
                    if (!dummyEntityRef.isValid) return@execute
                    val dummyPlayer = dummyStore.getComponent(dummyEntityRef, Player.getComponentType()) ?: return@execute
                    dummyPlayer.windowManager.closeWindow(dummyEntityRef, windowId, dummyStore)
                }
                true
            }

            else -> false
        }
    }

    fun unbindViewer(viewerUuid: UUID) {
        activeByViewer[viewerUuid]?.let { session ->
            unbindSession(session, resetDummy = true)
        }
    }

    fun unbindDummy(dummyUuid: UUID) {
        pendingBindings.remove(dummyUuid)
        activeByDummy[dummyUuid]?.let { session ->
            unbindSession(session, resetDummy = false)
        }
    }

    fun unbindPlayer(uuid: UUID) {
        unbindViewer(uuid)
        unbindDummy(uuid)
    }

    private fun sendForwardedPacket(viewerRef: PlayerRef, packet: ToClientPacket, noCache: Boolean) {
        isForwardingOutbound.set(true)
        try {
            if (noCache) {
                viewerRef.packetHandler.writeNoCache(packet)
            } else {
                viewerRef.packetHandler.write(packet)
            }
        } finally {
            isForwardingOutbound.set(false)
        }
    }

    private fun resolveOrActivateSession(dummyRef: PlayerRef, packet: ToClientPacket): ProxySession? {
        val isNewRootUi = (packet is CustomPage && packet.isInitial) ||
            packet is OpenWindow ||
            (packet is SetPage && packet.page != Page.None)

        val pending = pendingBindings[dummyRef.uuid]
        if (pending != null && isNewRootUi) {
            pendingBindings.remove(dummyRef.uuid, pending)
            if (System.currentTimeMillis() - pending.createdAtMs <= PENDING_BINDING_TTL_MS &&
                pending.viewerRef.isValid
            ) {
                activeByDummy[dummyRef.uuid]?.let { existing ->
                    unbindSession(existing, resetDummy = false)
                }
                unbindViewer(pending.viewerRef.uuid)

                val session = ProxySession(dummyRef, pending.viewerRef)
                activeByDummy[dummyRef.uuid] = session
                activeByViewer[pending.viewerRef.uuid] = session
                return session
            }
        }

        activeByDummy[dummyRef.uuid]?.let { existing ->
            if (existing.viewerRef.isValid) {
                if (packet is CustomPage && packet.isInitial) {
                    existing.closingOnAck = false
                    existing.initialDispatched = false
                }
                return existing
            }
            unbindSession(existing, resetDummy = true)
        }

        return null
    }

    private fun unbindSession(session: ProxySession, resetDummy: Boolean) {
        val removedFromDummy = activeByDummy.remove(session.dummyRef.uuid, session)
        val removedFromViewer = activeByViewer.remove(session.viewerRef.uuid, session)
        if (!resetDummy || (!removedFromDummy && !removedFromViewer)) return

        val windowIds = session.openWindowIds.toList()
        session.openWindowIds.clear()
        resetDummyUiState(session.dummyRef, windowIds)
    }

    private fun clampDummyInitialAcks(dummyRef: PlayerRef) {
        val dummyEntityRef = dummyRef.reference ?: return
        if (!dummyRef.isValid || !dummyEntityRef.isValid) return

        val dummyStore = dummyEntityRef.store
        val world = dummyStore.externalData.world
        val clamp = Runnable {
            if (!dummyEntityRef.isValid) return@Runnable
            val dummyPlayer = dummyStore.getComponent(dummyEntityRef, Player.getComponentType()) ?: return@Runnable
            val ackCounter = requiredAcksField.get(dummyPlayer.pageManager) as AtomicInteger
            val current = ackCounter.get()
            if (current > 1) {
                ackCounter.compareAndSet(current, 1)
            }
        }
        if (world.isInThread) {
            clamp.run()
        } else {
            world.execute(clamp)
        }
    }

    private fun resetDummyUiState(dummyRef: PlayerRef, windowIds: Collection<Int> = emptyList()) {
        val dummyEntityRef = dummyRef.reference ?: return
        if (!dummyRef.isValid || !dummyEntityRef.isValid) return

        val dummyStore = dummyEntityRef.store
        dummyStore.externalData.world.execute {
            if (!dummyEntityRef.isValid) return@execute
            val dummyPlayer = dummyStore.getComponent(dummyEntityRef, Player.getComponentType()) ?: return@execute
            dummyPlayer.pageManager.let { pm ->
                if (pm.customPage is RespawnPage) {
                    legacyCustomPageField.set(pm, null)
                } else {
                    pm.resetPages(dummyRef)
                }
                pm.clearLegacyCustomPageAcknowledgements()
            }
            for (windowId in windowIds) {
                dummyPlayer.windowManager.getWindow(windowId) ?: continue
                dummyPlayer.windowManager.closeWindow(dummyEntityRef, windowId, dummyStore)
            }
        }
    }

    private fun closeViewerPage(viewerRef: PlayerRef) {
        val viewerEntityRef = viewerRef.reference ?: return
        if (!viewerRef.isValid || !viewerEntityRef.isValid) return

        val viewerStore = viewerEntityRef.store
        viewerStore.externalData.world.execute {
            if (!viewerEntityRef.isValid || activeByViewer.containsKey(viewerRef.uuid)) return@execute
            val viewerPlayer = viewerStore.getComponent(viewerEntityRef, Player.getComponentType()) ?: return@execute
            viewerPlayer.pageManager.setPage(viewerEntityRef, viewerStore, Page.None)
        }
    }
}
