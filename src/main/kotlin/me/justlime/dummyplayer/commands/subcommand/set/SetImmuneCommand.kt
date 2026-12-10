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

class SetImmuneCommand : AbstractPlayerCommand("immune", "Toggle hit-immune mode so dummy takes hits with 0 damage") {
    private val dummyNameArg: RequiredArg<PlayerRef> = withRequiredArg(
        "name",
        "Provide Dummy Name",
        dummyArgumentType()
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
        val entityRef = dummyRef.reference
        if (entityRef == null || !entityRef.isValid) {
            context.sendMessage(Message.raw("Dummy '${dummyRef.username}' is not currently spawned in a world."))
            return
        }

        val targetWorld = entityRef.store.externalData.world
        val runUpdate = Runnable {
            val result = DummyPlayerService.setImmune(dummyRef.username, null)
            if (result == null) {
                context.sendMessage(Message.raw("Could not update immune state for '${dummyRef.username}'."))
            } else if (result) {
                context.sendMessage(Message.raw("Immune mode enabled for '${dummyRef.username}'"))
            } else {
                context.sendMessage(Message.raw("Immune mode disabled for '${dummyRef.username}'."))
            }
        }
        if (targetWorld.isInThread) {
            runUpdate.run()
        } else {
            targetWorld.execute(runUpdate)
        }
    }
}
