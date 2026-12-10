package me.justlime.dummyplayer.commands.subcommand.hud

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
import me.justlime.dummyplayer.commands.dummyHudTargetArgumentType
import me.justlime.dummyplayer.service.DummyHealthHudService
import me.justlime.dummyplayer.service.DummyPlayerService

class HudDummyCommand : AbstractPlayerCommand("hud", "Show a dummy's health HUD at top right or 'off' to hide") {

    private val targetArg: RequiredArg<String> = withRequiredArg(
        "target",
        "Dummy name to watch, or 'off' to hide the HUD",
        dummyHudTargetArgumentType()
    )

    init {
        requirePermission(DummyPermission.HUD)
    }

    override fun execute(
        context: CommandContext,
        store: Store<EntityStore?>,
        refStore: Ref<EntityStore?>,
        playerRef: PlayerRef,
        world: World
    ) {
        val target = targetArg.get(context)?.trim()
        if (target.isNullOrEmpty()) {
            context.sendMessage(Message.raw("Usage: /dummy hud <name|off>"))
            return
        }

        if (target.equals("off", ignoreCase = true)) {
            val wasActive = DummyHealthHudService.hideHud(playerRef)
            if (wasActive) {
                context.sendMessage(Message.raw("Dummy health HUD hidden."))
            } else {
                context.sendMessage(Message.raw("Dummy health HUD is already hidden."))
            }
            return
        }

        val dummyRef = DummyPlayerService.getDummy(target)
        val dummyEntityRef = dummyRef?.reference
        if (dummyRef == null || dummyEntityRef == null || !dummyEntityRef.isValid) {
            context.sendMessage(Message.raw("Dummy '$target' is not currently spawned in a world."))
            return
        }

        DummyHealthHudService.showHud(playerRef, dummyRef)
        context.sendMessage(Message.raw("Showing health HUD for '${dummyRef.username}' (use '/dummy hud off' to hide)."))
    }
}
