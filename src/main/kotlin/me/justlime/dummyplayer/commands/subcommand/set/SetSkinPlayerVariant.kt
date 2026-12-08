package me.justlime.dummyplayer.commands.subcommand.set

import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.command.system.CommandContext
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.world.World
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.DummyPermission
import me.justlime.dummyplayer.commands.dummyArgumentType
import me.justlime.dummyplayer.service.DummyPlayerService
import me.justlime.dummyplayer.utilities.Utilities

class SetSkinPlayerVariant : AbstractPlayerCommand("Update a dummy's skin from a user") {
    var dummyNameArg: RequiredArg<PlayerRef> = withRequiredArg(
        "name", "Provide Dummy Name", dummyArgumentType()
    )
    private val skinSourceArg: RequiredArg<String> = withRequiredArg("skin", "Username to copy skin from", ArgTypes.STRING)

    init {
        requirePermission(DummyPermission.SET)
    }

    override fun execute(
        context: CommandContext,
        store: Store<EntityStore?>,
        refStore: Ref<EntityStore?>,
        playerRef: PlayerRef,
        world: World
    ) {
        val dummyRef = dummyNameArg.get(context)
        if (dummyRef == null) {
            context.sendMessage(Message.raw("Could not find a dummy."))
            return
        }
        val dummyName = dummyRef.username
        val skinSource = skinSourceArg.get(context)

        context.sendMessage(Message.raw("Fetching skin from player '$skinSource' for dummy '$dummyName'..."))
        Utilities.refreshSkin(skinSource).thenAccept { newSkin ->
            if (newSkin == null) {
                playerRef.sendMessage(Message.raw("Could not find skin for user '$skinSource'."))
                return@thenAccept
            }
            val targetWorld = dummyRef.reference?.store?.externalData?.world ?: world
            targetWorld.execute {
                if (DummyPlayerService.updateSkin(dummyRef, newSkin)) {
                    playerRef.sendMessage(Message.raw("Updated '$dummyName' with $skinSource's skin."))
                } else {
                    playerRef.sendMessage(Message.raw("Failed to update skin for: $dummyName"))
                }
            }
        }
    }
}
