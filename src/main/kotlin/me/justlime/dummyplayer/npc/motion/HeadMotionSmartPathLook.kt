package me.justlime.dummyplayer.npc.motion

import com.google.gson.JsonElement
import com.hypixel.hytale.component.ComponentAccessor
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport
import com.hypixel.hytale.server.npc.asset.builder.Feature
import com.hypixel.hytale.server.npc.corecomponents.HeadMotionBase
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderHeadMotionBase
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport
import com.hypixel.hytale.server.npc.instructions.HeadMotion
import com.hypixel.hytale.server.npc.movement.Steering
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider
import com.hypixel.hytale.server.npc.util.NPCPhysicsMath
import me.justlime.dummyplayer.npc.DummyNpcWorldHelper
import me.justlime.dummyplayer.npc.VoxelPathfinder
import org.joml.Vector3d
import kotlin.math.atan2
import kotlin.math.hypot

class BuilderHeadMotionSmartPathLook : BuilderHeadMotionBase() {
    override fun getShortDescription(): String =
        "Player-like head look: looks down/back when sneak-bridging, looks at block when breaking, looks forward/at target otherwise"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): HeadMotion = HeadMotionSmartPathLook(this)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): BuilderHeadMotionSmartPathLook {
        requireFeature(Feature.AnyPosition)
        return this
    }
}

class HeadMotionSmartPathLook(builder: BuilderHeadMotionSmartPathLook) : HeadMotionBase(builder) {
    private val targetVec = Vector3d()

    override fun computeSteering(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        sensorInfo: InfoProvider?,
        dt: Double,
        desiredSteering: Steering,
        componentAccessor: ComponentAccessor<EntityStore>
    ): Boolean {
        val posProvider = sensorInfo?.positionProvider
        if (sensorInfo == null || !sensorInfo.hasPosition() || posProvider == null || !posProvider.providePosition(targetVec)) {
            desiredSteering.clear()
            return true
        }

        val transform = componentAccessor.getComponent(ref, TransformComponent.getComponentType())
        if (transform == null) {
            desiredSteering.clear()
            return true
        }

        val pos = transform.position
        val session = VoxelPathfinder.getSession(ref, componentAccessor)
        val step = session?.currentStep()
        val world = componentAccessor.getExternalData().world
        val chunkStore = world.chunkStore

        desiredSteering.clearTranslation()

        if (step != null) {
            when (step.type) {
                VoxelPathfinder.StepType.BRIDGE -> {
                    val isPillarUp = step.destX == step.anchorX && step.destZ == step.anchorZ && step.destFootY > step.anchorFootY
                    val isStaircaseUp = step.destFootY > step.anchorFootY && !isPillarUp
                    when {
                        isPillarUp -> {
                            desiredSteering.setYaw(transform.rotation.yaw())
                            desiredSteering.setPitch(-1.45f)
                        }
                        isStaircaseUp -> {
                            val dirX = (step.destX + 0.5) - pos.x
                            val dirZ = (step.destZ + 0.5) - pos.z
                            if (hypot(dirX, dirZ) > 1e-4) {
                                desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(dirX, dirZ, transform.rotation.yaw()))
                                desiredSteering.setPitch(-0.45f)
                            }
                        }
                        else -> {
                            val dirX = (step.destX + 0.5) - pos.x
                            val dirZ = (step.destZ + 0.5) - pos.z
                            if (hypot(dirX, dirZ) > 1e-4) {
                                desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(-dirX, -dirZ, transform.rotation.yaw()))
                                desiredSteering.setPitch(-0.95f)
                            }
                        }
                    }
                    return true
                }

                VoxelPathfinder.StepType.BREAK -> {
                    val b1 = step.auxBlock
                    val b2 = step.auxBlock2
                    val focus = when {
                        b1 != null && !DummyNpcWorldHelper.isPassableAt(chunkStore, b1.x, b1.y, b1.z) -> b1
                        b2 != null && !DummyNpcWorldHelper.isPassableAt(chunkStore, b2.x, b2.y, b2.z) -> b2
                        else -> null
                    }
                    if (focus != null) {
                        val dx = (focus.x + 0.5) - pos.x
                        val dy = (focus.y + 0.5) - (pos.y + 1.5)
                        val dz = (focus.z + 0.5) - pos.z
                        val horiz = hypot(dx, dz)
                        if (horiz > 1e-4) {
                            desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(dx, dz, transform.rotation.yaw()))
                            desiredSteering.setPitch(atan2(dy, horiz).toFloat().coerceIn(-1.2f, 1.2f))
                        }
                        return true
                    }
                }

                VoxelPathfinder.StepType.WALK,
                VoxelPathfinder.StepType.JUMP -> {
                    val dx = (step.destX + 0.5) - pos.x
                    val dz = (step.destZ + 0.5) - pos.z
                    if (hypot(dx, dz) > 1e-4) {
                        desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(dx, dz, transform.rotation.yaw()))
                        desiredSteering.setPitch(0f)
                        return true
                    }
                }

                VoxelPathfinder.StepType.MANTLE -> {
                    val dx = (step.destX + 0.5) - pos.x
                    val dz = (step.destZ + 0.5) - pos.z
                    if (hypot(dx, dz) > 1e-4) {
                        desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(dx, dz, transform.rotation.yaw()))
                        desiredSteering.setPitch(0.55f)
                        return true
                    }
                }
            }
        }

        val dx = targetVec.x - pos.x
        val dy = targetVec.y - pos.y
        val dz = targetVec.z - pos.z
        val horiz = hypot(dx, dz)
        if (horiz > 1e-4) {
            desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(dx, dz, transform.rotation.yaw()))
            desiredSteering.setPitch(atan2(dy, horiz).toFloat().coerceIn(-1.1f, 1.1f))
        }
        return true
    }
}
