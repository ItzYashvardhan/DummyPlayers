package me.justlime.dummyplayer.commands.subcommand.create

import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.server.core.command.system.CommandContext
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.world.World
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.asset.builder.BuilderInfo
import com.hypixel.hytale.server.npc.commands.NPCCommand
import me.justlime.dummyplayer.DummyPermission

class CreateDummySimpleVariant : AbstractPlayerCommand("Create a single dummy") {
    init {
        requirePermission(DummyPermission.CREATE)
    }

    private val nameArgument = withRequiredArg("name", "Provide Player Name", ArgTypes.STRING)
    private val pingArg = withOptionalArg("ping", "Simulated ping in ms", ArgTypes.INTEGER)
    private val roleArg = withOptionalArg("role", "NPC role for the dummy", NPCCommand.NPC_ROLE)
    private val immuneArg = withOptionalArg("immune", "Take hits with 0 damage", ArgTypes.BOOLEAN)
    private val persistentArg = withOptionalArg("persistent", "Persist player data and auto-join on restart", ArgTypes.BOOLEAN)

    override fun execute(context: CommandContext, store: Store<EntityStore>, refStore: Ref<EntityStore>, playerRef: PlayerRef, world: World) {
        DummySpawnLogic.executeSpawn(
            playerRef = playerRef,
            world = world,
            store = store,
            ref = refStore,
            name = nameArgument.get(context),
            ping = (pingArg.get(context) ?: 0).toLong(),
            roleName = roleArg.get(context)?.keyName,
            immune = immuneArg.get(context) ?: false,
            persistent = persistentArg.get(context) ?: false,
        )
    }
}




