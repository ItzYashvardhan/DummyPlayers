package me.justlime.dummyplayer.commands.subcommand.chat

import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.protocol.packets.interface_.ChatMessage
import com.hypixel.hytale.server.core.HytaleServer
import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.command.system.CommandContext
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand
import com.hypixel.hytale.server.core.permissions.HytalePermissions
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.world.World
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.DummyPermission
import me.justlime.dummyplayer.commands.dummyArgumentType
import me.justlime.dummyplayer.service.DummyUIProxyService

class ChatDummyCommand : AbstractPlayerCommand("chat", "Send a chat message or command as a dummy player") {

    var nameArgument: RequiredArg<PlayerRef> = withRequiredArg(
        "name",
        "Provide Dummy Name",
        dummyArgumentType()
    )
    var chatArgument: RequiredArg<String> = withRequiredArg("message", "Message to send", ArgTypes.GREEDY_STRING)

    init {
        requirePermission(DummyPermission.CHAT)
    }

    override fun execute(
        context: CommandContext,
        store: Store<EntityStore?>,
        refStore: Ref<EntityStore?>,
        playerRef: PlayerRef,
        world: World
    ) {
        val dummyRef = nameArgument.get(context)
        if (dummyRef == null) {
            context.sendMessage(Message.raw("Could not find dummy player."))
            return
        }
        val name = dummyRef.username
        val message = chatArgument.get(context)
        if (message == null) {
            context.sendMessage(Message.raw("Please provide a message to send."))
            return
        }

        if (message.startsWith("/")) {
            val command = message.removePrefix("/")
            val targetWorld = dummyRef.reference?.store?.externalData?.world ?: world
            targetWorld.execute {
                if (!playerRef.isValid || !dummyRef.isValid) return@execute
                DummyUIProxyService.bindCommandViewer(dummyRef, playerRef)
                HytaleServer.get().commandManager.handleCommand(dummyRef, command)
            }
        } else {
            dummyRef.packetHandler.handle(ChatMessage(message))
        }

    }
}