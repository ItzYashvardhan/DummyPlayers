package me.justlime.dummyplayer.commands.subcommand.set

import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.math.vector.Rotation3f
import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.command.system.CommandContext
import com.hypixel.hytale.server.core.command.system.arguments.system.OptionalArg
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes
import com.hypixel.hytale.server.core.command.system.arguments.types.Coord
import com.hypixel.hytale.server.core.command.system.arguments.types.RelativeFloat
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.world.World
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.DummyPermission
import me.justlime.dummyplayer.commands.dummyArgumentType
import me.justlime.dummyplayer.service.DummyPlayerService
import org.joml.Vector3d

class SetSpawnCommand : AbstractPlayerCommand("spawn", "Set Dummy Spawnpoint") {

    var nameArgument: RequiredArg<PlayerRef> = withRequiredArg("name", "Provide Dummy Name", dummyArgumentType())

    private val xArg: OptionalArg<Coord> = withOptionalArg("x", "X coordinate", ArgTypes.RELATIVE_DOUBLE_COORD)
    private val yArg: OptionalArg<Coord> = withOptionalArg("y", "Y coordinate", ArgTypes.RELATIVE_DOUBLE_COORD)
    private val zArg: OptionalArg<Coord> = withOptionalArg("z", "Z coordinate", ArgTypes.RELATIVE_DOUBLE_COORD)
    private val yawArg: OptionalArg<RelativeFloat> = withOptionalArg("yaw", "Yaw rotation", ArgTypes.RELATIVE_FLOAT)
    private val pitchArg: OptionalArg<RelativeFloat> =
        withOptionalArg("pitch", "Pitch rotation", ArgTypes.RELATIVE_FLOAT)
    private val rollArg: OptionalArg<RelativeFloat> = withOptionalArg("roll", "Roll rotation", ArgTypes.RELATIVE_FLOAT)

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
        val dummyPlayerRef = nameArgument.get(context)
        val worldStore = world.entityStore.store

        if (dummyPlayerRef == null) {
            context.sendMessage(Message.raw("Could not find a dummy named '$dummyPlayerRef'."))
            return
        }

        val dummyEntityRef = dummyPlayerRef.reference
        if (dummyPlayerRef.username !in DummyPlayerService.getDummyNames()) {
            context.sendMessage(Message.raw("'$dummyPlayerRef' is not a Dummy Player."))
        }

        if (dummyEntityRef == null || !dummyEntityRef.isValid) {
            context.sendMessage(Message.raw("Dummy '$dummyPlayerRef' is not in a valid state."))
            return
        }

        val executorTransform = worldStore.getComponent(dummyEntityRef, TransformComponent.getComponentType())?.clone()
        val basePos = executorTransform?.position ?: Vector3d(0.0, 0.0, 0.0)
        val baseRot = executorTransform?.rotation ?: Rotation3f(0.0f, 0.0f, 0.0f)

        val x = xArg.get(context)?.resolveXZ(basePos.x) ?: basePos.x
        val z = zArg.get(context)?.resolveXZ(basePos.z) ?: basePos.z

        val y = try {
            yArg.get(context)?.resolveYAtWorldCoords(basePos.y, world, x, z) ?: basePos.y
        } catch (e: Exception) {
            context.sendMessage(Message.raw("Failed to resolve Y coordinate. Defaulting to current height."))
            basePos.y
        }

        val yaw = yawArg.get(context)?.resolve(baseRot.y) ?: baseRot.y
        val pitch = pitchArg.get(context)?.resolve(baseRot.x) ?: baseRot.x
        val roll = rollArg.get(context)?.resolve(baseRot.z) ?: baseRot.z

        val pos = Vector3d(x, y, z)
        val rot = Rotation3f(pitch, yaw, roll)

        DummyPlayerService.setPlayerCustomSpawn(dummyEntityRef, worldStore, world.name, pos,rot, "${dummyPlayerRef}_spawn")
        context.sendMessage(Message.raw("Spawn point updated for $dummyPlayerRef"))
    }
}