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
import org.joml.Vector3d
import kotlin.math.hypot

class BuilderHeadMotionBridgeLook : BuilderHeadMotionBase() {
    override fun getShortDescription(): String =
        "Looks forward toward the island before the edge, then looks backward and down while sneak-bridging"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): HeadMotion = HeadMotionBridgeLook(this)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): BuilderHeadMotionBridgeLook {
        requireFeature(Feature.AnyPosition)
        return this
    }
}

class HeadMotionBridgeLook(builder: BuilderHeadMotionBridgeLook) : HeadMotionBase(builder) {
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
        val session = DummyNpcWorldHelper.getBridgeSession(ref, componentAccessor)

        desiredSteering.clearTranslation()

        if (session != null && session.sneakBridging) {
            val cell = session.currentCell()
            val dirX: Double
            val dirZ: Double
            if (cell != null) {
                dirX = (cell.x + 0.5) - pos.x
                dirZ = (cell.z + 0.5) - pos.z
            } else {
                dirX = targetVec.x - pos.x
                dirZ = targetVec.z - pos.z
            }

            if (hypot(dirX, dirZ) > 1e-4) {
                val backwardYaw = NPCPhysicsMath.headingFromDirection(-dirX, -dirZ, transform.rotation.yaw())
                desiredSteering.setYaw(backwardYaw)
                // Negative pitch looks down at the outer block corner while sneak-bridging
                desiredSteering.setPitch(-0.95f)
            }
            return true
        }

        val dirX = targetVec.x - pos.x
        val dirZ = targetVec.z - pos.z
        if (hypot(dirX, dirZ) > 1e-4) {
            desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(dirX, dirZ, transform.rotation.yaw()))
            desiredSteering.setPitch(0f)
        }
        return true
    }
}
