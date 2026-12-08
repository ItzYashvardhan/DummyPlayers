package me.justlime.dummyplayer.commands.subcommand.set

import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.command.system.CommandContext
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.world.World
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.DummyPermission
import me.justlime.dummyplayer.commands.dummyArgumentType
import me.justlime.dummyplayer.service.DummyPlayerService
import me.justlime.dummyplayer.utilities.Utilities

class SetSkinDefaultVariant : AbstractPlayerCommand("Reset a dummy's skin to default") {
    var dummyNameArg: RequiredArg<PlayerRef> = withRequiredArg(
        "name", "Provide Dummy Name", dummyArgumentType()
    )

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

        context.sendMessage(Message.raw("Resetting skin for dummy '$dummyName'..."))
        Utilities.refreshSkin(dummyName).thenAccept { fetchedSkin ->
            val finalSkin = fetchedSkin ?: Utilities.generateDefaultSkin()
            val targetWorld = dummyRef.reference?.store?.externalData?.world ?: world
            targetWorld.execute {
                if (DummyPlayerService.updateSkin(dummyRef, finalSkin)) {
                    val resultMsg = if (fetchedSkin != null) {
                        "Updated '$dummyName' with $dummyName's skin."
                    } else {
                        "Could not find skin for user '$dummyName'. Reset '$dummyName' to a default skin."
                    }
                    playerRef.sendMessage(Message.raw(resultMsg))
                } else {
                    playerRef.sendMessage(Message.raw("Failed to update skin for: $dummyName"))
                }
            }
        }
    }
}
