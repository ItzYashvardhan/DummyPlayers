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
import com.hypixel.hytale.server.npc.asset.builder.BuilderInfo
import com.hypixel.hytale.server.npc.commands.NPCCommand
import me.justlime.dummyplayer.DummyPermission
import me.justlime.dummyplayer.commands.dummyArgumentType
import me.justlime.dummyplayer.service.DummyPlayerService

class SetRoleCommand : AbstractPlayerCommand("role", "Set dummy role") {
    var dummyNameArg: RequiredArg<PlayerRef> = withRequiredArg(
        "name",
        "Provide Dummy Name",
        dummyArgumentType()
    )
    private val roleNameArg: RequiredArg<BuilderInfo> = withRequiredArg("role", "Name of the role", NPCCommand.NPC_ROLE)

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
        val roleName = roleNameArg.get(context)

        DummyPlayerService.setRole(dummyName, roleName.keyName)
        context.sendMessage(Message.raw("Role for dummy '$dummyName' set to '${roleName.keyName}'."))
    }
}
