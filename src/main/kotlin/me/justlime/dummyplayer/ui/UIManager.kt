package me.justlime.dummyplayer.ui

import com.hypixel.hytale.codec.Codec
import com.hypixel.hytale.codec.KeyedCodec
import com.hypixel.hytale.codec.builder.BuilderCodec
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.protocol.packets.interface_.ChatMessage
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType
import com.hypixel.hytale.server.core.HytaleServer
import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.entity.entities.Player
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage
import com.hypixel.hytale.server.core.ui.DropdownEntryInfo
import com.hypixel.hytale.server.core.ui.LocalizableString
import com.hypixel.hytale.server.core.ui.builder.EventData
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.listener.DummyChatListener
import me.justlime.dummyplayer.service.DummyPlayerService
import me.justlime.dummyplayer.service.DummySelectorService
import me.justlime.dummyplayer.service.DummyUIProxyService
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

object UIManager {
    const val PATH = "Pages/Dummy/DummyMenu.ui"

    private val openPages = ConcurrentHashMap<UUID, DummyManagerPage>()

    fun open(playerRef: PlayerRef) {
        val entityRef = playerRef.reference ?: run {
            playerRef.sendMessage(Message.raw("Player entity reference is null"))
            return
        }
        if (!entityRef.isValid) return

        val store = entityRef.store
        val world = store.externalData.world
        val openOnWorld = Runnable {
            if (!entityRef.isValid) return@Runnable
            DummyUIProxyService.unbindViewer(playerRef.uuid)
            val playerComponent = store.getComponent(entityRef, Player.getComponentType())
            if (playerComponent == null) {
                playerRef.sendMessage(Message.raw("Player component is null"))
                return@Runnable
            }
            val page = DummyManagerPage(playerRef)
            openPages[playerRef.uuid] = page
            playerComponent.pageManager.openCustomPage(entityRef, store, page)
        }

        if (world.isInThread) {
            openOnWorld.run()
        } else {
            world.execute(openOnWorld)
        }
    }

    /**
     * Pushes a live incremental UI update to any viewer currently watching [dummyName].
     */
    fun onDummyMessage(dummyName: String) {
        if (openPages.isEmpty()) return

        val watchers = DummySelectorService.getPlayersWatchingDummy(dummyName)
        for (playerUuid in watchers) {
            val page = openPages[playerUuid] ?: continue
            val entityRef = page.viewerRef.reference ?: continue
            if (!entityRef.isValid) continue

            val world = entityRef.store.externalData.world
            world.execute {
                if (openPages[playerUuid] !== page || !entityRef.isValid) return@execute
                val currentSelected = DummySelectorService.getSelectedDummy(playerUuid) ?: return@execute
                page.refreshChatMessages(currentSelected)
            }
        }
    }

    fun cleanup(playerUuid: UUID) {
        openPages.remove(playerUuid)
    }

    internal fun sendChat(dummyRef: PlayerRef, input: String, viewerRef: PlayerRef? = null) {
        if (input.isBlank()) return

        if (!dummyRef.isValid) {
            dummyRef.sendMessage(Message.raw("reference not found or invalid entity"))
            return
        }
        val store = dummyRef.reference?.store ?: return
        val world = store.externalData.world
        world.execute {
            val future: CompletableFuture<Void> = if (input.startsWith("/")) {
                if (viewerRef != null) {
                    DummyUIProxyService.bindCommandViewer(dummyRef, viewerRef)
                }
                HytaleServer.get().commandManager.handleCommand(dummyRef, input.removePrefix("/"))
            } else {
                dummyRef.packetHandler.handle(ChatMessage(input))
                CompletableFuture.completedFuture(null)
            }
            future.whenComplete { _, exception ->
                exception?.printStackTrace()
            }
        }
    }

    class DummyManagerPage(val viewerRef: PlayerRef) : InteractiveCustomUIPage<DummyPageEventData>(
        viewerRef,
        CustomPageLifetime.CanDismiss,
        DummyPageEventData.CODEC
    ) {
        override fun build(
            ref: Ref<EntityStore>,
            commandBuilder: UICommandBuilder,
            eventBuilder: UIEventBuilder,
            store: Store<EntityStore>
        ) {
            commandBuilder.append(PATH)

            val selectedDummy = DummySelectorService.getSelectedDummy(viewerRef.uuid)
            val dummyEntries = DummyPlayerService.getDummyNames()
                .sorted()
                .map { DropdownEntryInfo(LocalizableString.fromString(it), it) }

            commandBuilder.set("#DummyList.Entries", dummyEntries)
            commandBuilder.set("#DummyList.Value", selectedDummy ?: "")

            buildChatList(commandBuilder, selectedDummy)

            eventBuilder.addEventBinding(
                CustomUIEventBindingType.ValueChanged,
                "#DummyList",
                EventData.of(DummyPageEventData.KEY_ACTION, DummyPageEventData.ACTION_SELECT)
                    .append(DummyPageEventData.KEY_SELECTED_DUMMY, "#DummyList.Value"),
                false
            )
            eventBuilder.addEventBinding(
                CustomUIEventBindingType.Validating,
                "#ChatInput",
                EventData.of(DummyPageEventData.KEY_ACTION, DummyPageEventData.ACTION_SEND)
                    .append(DummyPageEventData.KEY_CHAT_INPUT, "#ChatInput.Value"),
                false
            )
            eventBuilder.addEventBinding(
                CustomUIEventBindingType.Activating,
                "#SendButton",
                EventData.of(DummyPageEventData.KEY_ACTION, DummyPageEventData.ACTION_SEND)
                    .append(DummyPageEventData.KEY_CHAT_INPUT, "#ChatInput.Value"),
                false
            )
        }

        override fun handleDataEvent(
            ref: Ref<EntityStore>,
            store: Store<EntityStore>,
            data: DummyPageEventData
        ) {
            when (data.action) {
                DummyPageEventData.ACTION_SELECT -> {
                    val selected = data.selectedDummy?.takeIf { it.isNotBlank() } ?: return
                    DummySelectorService.selectDummy(viewerRef.uuid, selected)
                    refreshChatMessages(selected)
                }

                DummyPageEventData.ACTION_SEND -> {
                    val input = data.chatInput
                    if (input.isNullOrBlank()) return

                    val currentDummy = DummySelectorService.getSelectedDummy(viewerRef.uuid)
                    if (currentDummy == null) {
                        viewerRef.sendMessage(Message.raw("You must select a dummy"))
                        return
                    }

                    val dummyRef = DummyPlayerService.getDummy(currentDummy)
                    if (dummyRef == null) {
                        viewerRef.sendMessage(Message.raw("Dummy Ref not found"))
                        return
                    }

                    val commandBuilder = UICommandBuilder()
                    commandBuilder.set("#ChatInput.Value", "")
                    sendUpdate(commandBuilder, null, false)

                    sendChat(dummyRef, input, viewerRef)
                }
            }
        }

        override fun onDismiss(ref: Ref<EntityStore>, store: Store<EntityStore>) {
            openPages.remove(viewerRef.uuid, this)
        }

        fun refreshChatMessages(dummyName: String) {
            val commandBuilder = UICommandBuilder()
            buildChatList(commandBuilder, dummyName)
            sendUpdate(commandBuilder, null, false)
        }

        private fun buildChatList(commandBuilder: UICommandBuilder, dummyName: String?) {
            commandBuilder.clear("#ChatList")

            val messages = if (dummyName != null) DummyChatListener.getLogForUI(dummyName) else emptyList()
            if (messages.isEmpty()) {
                commandBuilder.appendInline(
                    "#ChatList",
                    "Label { Style: (FontSize: 15, TextColor: #878e9c); Text: \"No messages yet.\"; }"
                )
                return
            }

            for ((index, message) in messages.withIndex()) {
                commandBuilder.appendInline(
                    "#ChatList",
                    "Label { Anchor: (Bottom: 4); Style: (FontSize: 16, TextColor: #ffffff, Wrap: true); }"
                )
                commandBuilder.set("#ChatList[$index].TextSpans", message)
            }
        }
    }

    class DummyPageEventData {
        var action: String? = null
        var selectedDummy: String? = null
        var chatInput: String? = null

        companion object {
            const val KEY_ACTION = "Action"
            const val KEY_SELECTED_DUMMY = "@SelectedDummy"
            const val KEY_CHAT_INPUT = "@ChatInput"

            const val ACTION_SELECT = "SELECT"
            const val ACTION_SEND = "SEND"

            @JvmField
            val CODEC: BuilderCodec<DummyPageEventData> =
                BuilderCodec.builder(DummyPageEventData::class.java) { DummyPageEventData() }
                    .append(
                        KeyedCodec(KEY_ACTION, Codec.STRING),
                        { data, value -> data.action = value },
                        { data -> data.action }
                    ).add()
                    .append(
                        KeyedCodec(KEY_SELECTED_DUMMY, Codec.STRING),
                        { data, value -> data.selectedDummy = value },
                        { data -> data.selectedDummy }
                    ).add()
                    .append(
                        KeyedCodec(KEY_CHAT_INPUT, Codec.STRING),
                        { data, value -> data.chatInput = value },
                        { data -> data.chatInput }
                    ).add()
                    .build()
        }
    }
}
