package me.justlime.dummyplayer.commands.subcommand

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
import com.hypixel.hytale.server.core.permissions.HytalePermissions
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.world.World
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.service.DummyPlayerService
import org.joml.Vector3d

class SetSpawnCommand : AbstractPlayerCommand("setspawn", "Set Dummy Spawnpoint") {
    var nameArgument: RequiredArg<String> = withRequiredArg("name", "Provide Player/Base Name", ArgTypes.STRING)
    private val xArg: OptionalArg<Coord> = withOptionalArg("x", "X coordinate", ArgTypes.RELATIVE_DOUBLE_COORD)
    private val yArg: OptionalArg<Coord> = withOptionalArg("y", "Y coordinate", ArgTypes.RELATIVE_DOUBLE_COORD)
    private val zArg: OptionalArg<Coord> = withOptionalArg("z", "Z coordinate", ArgTypes.RELATIVE_DOUBLE_COORD)
    private val yawArg: OptionalArg<RelativeFloat> = withOptionalArg("yaw", "Yaw rotation", ArgTypes.RELATIVE_FLOAT)
    private val pitchArg: OptionalArg<RelativeFloat> = withOptionalArg("pitch", "Pitch rotation", ArgTypes.RELATIVE_FLOAT)
    private val rollArg: OptionalArg<RelativeFloat> = withOptionalArg("roll", "Roll rotation", ArgTypes.RELATIVE_FLOAT)

    override fun canGeneratePermission(): Boolean = false

    init {
         requirePermission(HytalePermissions.fromCommand("dummy.follow"))
    }

    override fun execute(
        context: CommandContext,
        store: Store<EntityStore?>,
        refStore: Ref<EntityStore?>,
        playerRef: PlayerRef,
        world: World
    ) {
        val name = nameArgument.get(context)
        val store = world.entityStore.store
        val executorTransform = store.getComponent(refStore, TransformComponent.getComponentType())?.clone()
        val basePos = executorTransform?.position ?: Vector3d(0.0, 0.0, 0.0)
        val baseRot = executorTransform?.rotation ?: Rotation3f(0.0f, 0.0f, 0.0f)

        val x = xArg.get(context)?.resolveXZ(basePos.x) ?: basePos.x
        val z = zArg.get(context)?.resolveXZ(basePos.z) ?: basePos.z

        // Safely resolve Y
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
        val rot = Rotation3f(yaw, pitch, roll)
        DummyPlayerService.setSpawnPoint(name, pos, rot)
        context.sendMessage(Message.raw("Spawn point updated for $name"))
    }
}
