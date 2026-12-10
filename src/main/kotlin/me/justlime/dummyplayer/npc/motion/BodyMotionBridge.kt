package me.justlime.dummyplayer.npc.motion

import com.google.gson.JsonElement
import com.hypixel.hytale.component.ComponentAccessor
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.math.util.MathUtil
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport
import com.hypixel.hytale.server.npc.asset.builder.Feature
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder
import com.hypixel.hytale.server.npc.asset.builder.validators.DoubleRangeValidator
import com.hypixel.hytale.server.npc.asset.builder.validators.DoubleSingleValidator
import com.hypixel.hytale.server.npc.corecomponents.BodyMotionBase
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderBodyMotionBase
import com.hypixel.hytale.server.npc.instructions.BodyMotion
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport
import com.hypixel.hytale.server.npc.movement.Steering
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider
import com.hypixel.hytale.server.npc.util.NPCPhysicsMath
import me.justlime.dummyplayer.npc.DummyNpcWorldHelper
import org.joml.Vector3d
import org.joml.Vector3i
import kotlin.math.abs
import kotlin.math.hypot

class BuilderBodyMotionBridge : BuilderBodyMotionBase() {
    private val walkSpeed = DoubleHolder()
    private val sneakSpeed = DoubleHolder()
    private val stopDistance = DoubleHolder()

    override fun getShortDescription(): String =
        "Walks to the island edge, then sneaks backward along a 1-block-wide bridge line"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): BodyMotion = BodyMotionBridge(this, builderSupport)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): BuilderBodyMotionBridge {
        getDouble(
            data,
            "WalkSpeed",
            walkSpeed,
            0.7,
            DoubleRangeValidator.fromExclToIncl(0.0, 1.5),
            BuilderDescriptorState.Stable,
            "Relative horizontal walk speed before reaching the bridge edge",
            null
        )
        getDouble(
            data,
            "SneakSpeed",
            sneakSpeed,
            0.42,
            DoubleRangeValidator.fromExclToIncl(0.0, 1.0),
            BuilderDescriptorState.Stable,
            "Relative horizontal speed while sneaking backward across the bridge",
            null
        )
        getDouble(
            data,
            "StopDistance",
            stopDistance,
            1.2,
            DoubleSingleValidator.greater0(),
            BuilderDescriptorState.Stable,
            "Distance to target island block at which bridging stops",
            null
        )
        requireFeature(Feature.AnyPosition)
        return this
    }

    fun getWalkSpeed(support: BuilderSupport): Double = walkSpeed.get(support.executionContext)

    fun getSneakSpeed(support: BuilderSupport): Double = sneakSpeed.get(support.executionContext)

    fun getStopDistance(support: BuilderSupport): Double = stopDistance.get(support.executionContext)
}

class BodyMotionBridge(
    builder: BuilderBodyMotionBridge,
    support: BuilderSupport
) : BodyMotionBase(builder) {
    private val walkSpeed = builder.getWalkSpeed(support)
    private val sneakSpeed = builder.getSneakSpeed(support)
    private val stopDistanceSq = builder.getStopDistance(support).let { it * it }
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
            DummyNpcWorldHelper.clearBridgeSession(ref, componentAccessor)
            desiredSteering.clear()
            return false
        }

        val transform = componentAccessor.getComponent(ref, TransformComponent.getComponentType())
        if (transform == null) {
            desiredSteering.clear()
            return false
        }

        val pos = transform.position
        val dxTarget = targetVec.x - pos.x
        val dzTarget = targetVec.z - pos.z
        if (dxTarget * dxTarget + dzTarget * dzTarget <= stopDistanceSq) {
            DummyNpcWorldHelper.clearBridgeSession(ref, componentAccessor)
            desiredSteering.clear()
            return false
        }

        val world = componentAccessor.getExternalData().world
        val chunkStore = world.chunkStore
        val footY = MathUtil.floor(pos.y + 0.05)

        var session = DummyNpcWorldHelper.getBridgeSession(ref, componentAccessor)
        if (session == null || session.targetPos.distanceSquared(targetVec) > 1.5) {
            val curX = MathUtil.floor(pos.x)
            val curZ = MathUtil.floor(pos.z)
            val tx = MathUtil.floor(targetVec.x)
            val ty = MathUtil.floor(targetVec.y) - 1
            val tz = MathUtil.floor(targetVec.z)
            val path = DummyNpcWorldHelper.computeStraightBridgeLine(curX, footY - 1, curZ, tx, ty, tz)
            session = DummyNpcWorldHelper.BridgeSession(Vector3d(targetVec), path, stepIndex = 0, sneakBridging = false)
            DummyNpcWorldHelper.setBridgeSession(ref, componentAccessor, session)
        }

        if (!session.sneakBridging) {
            val distToTarget = hypot(dxTarget, dzTarget)
            var dirX = dxTarget / distToTarget
            var dirZ = dzTarget / distToTarget

            val curX = MathUtil.floor(pos.x)
            val curZ = MathUtil.floor(pos.z)

            // Sidestep small waist-high obstacles on the starting island
            val aheadSolidX = MathUtil.floor(pos.x + dirX * 0.75)
            val aheadSolidZ = MathUtil.floor(pos.z + dirZ * 0.75)
            if (!DummyNpcWorldHelper.isPassableAt(chunkStore, aheadSolidX, footY + 1, aheadSolidZ)) {
                val leftX = -dirZ
                val leftZ = dirX
                val lx = MathUtil.floor(pos.x + leftX * 0.85)
                val lz = MathUtil.floor(pos.z + leftZ * 0.85)
                if (DummyNpcWorldHelper.isPassableAt(chunkStore, lx, footY + 1, lz) &&
                    DummyNpcWorldHelper.hasSolidSupportInColumn(chunkStore, lx, lz, footY - 2, footY + 1)
                ) {
                    dirX = leftX
                    dirZ = leftZ
                } else {
                    val rightX = dirZ
                    val rightZ = -dirX
                    val rx = MathUtil.floor(pos.x + rightX * 0.85)
                    val rz = MathUtil.floor(pos.z + rightZ * 0.85)
                    if (DummyNpcWorldHelper.isPassableAt(chunkStore, rx, footY + 1, rz) &&
                        DummyNpcWorldHelper.hasSolidSupportInColumn(chunkStore, rx, rz, footY - 2, footY + 1)
                    ) {
                        dirX = rightX
                        dirZ = rightZ
                    }
                }
            }

            // Detect void edge ahead -> lock a fresh 1xN DDA path starting from current edge block & sneak backward
            val probeX = MathUtil.floor(pos.x + dirX * 0.75)
            val probeZ = MathUtil.floor(pos.z + dirZ * 0.75)
            val farProbeX = MathUtil.floor(pos.x + dirX * 1.0)
            val farProbeZ = MathUtil.floor(pos.z + dirZ * 1.0)
            val groundAhead = DummyNpcWorldHelper.hasSolidSupportInColumn(chunkStore, probeX, probeZ, footY - 2, footY + 1) &&
                DummyNpcWorldHelper.hasSolidSupportInColumn(chunkStore, farProbeX, farProbeZ, footY - 2, footY + 1)

            if (!groundAhead) {
                if (!DummyNpcWorldHelper.isDummyOnSolidGround(ref, componentAccessor)) {
                    desiredSteering.clear()
                    return false
                }
                val tx = MathUtil.floor(targetVec.x)
                val ty = MathUtil.floor(targetVec.y) - 1
                val tz = MathUtil.floor(targetVec.z)
                val edgePath = DummyNpcWorldHelper.computeStraightBridgeLine(curX, footY - 1, curZ, tx, ty, tz)
                val anchor = Vector3i(curX, footY - 1, curZ)
                session = DummyNpcWorldHelper.BridgeSession(
                    targetPos = Vector3d(targetVec),
                    path = edgePath,
                    stepIndex = 0,
                    sneakBridging = true,
                    anchorCell = anchor
                )
                DummyNpcWorldHelper.setBridgeSession(ref, componentAccessor, session)
                DummyNpcWorldHelper.setCrouching(ref, componentAccessor, true)
                desiredSteering.clearTranslation()
                desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(-dirX, -dirZ, transform.rotation.yaw()))
                return true
            }

            DummyNpcWorldHelper.setCrouching(ref, componentAccessor, false)
            desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(dirX, dirZ, transform.rotation.yaw()))
            desiredSteering.setTranslation(dirX * walkSpeed, 0.0, dirZ * walkSpeed)
            return true
        }

        // Abort sneak-bridging immediately if falling or block underneath was broken
        if (!DummyNpcWorldHelper.isDummyOnSolidGround(ref, componentAccessor)) {
            DummyNpcWorldHelper.clearBridgeSession(ref, componentAccessor)
            desiredSteering.clear()
            return false
        }

        // Sneak-bridging backward along the locked 1xN straight grid path
        DummyNpcWorldHelper.setCrouching(ref, componentAccessor, true)

        // Advance through cells we've already stepped onto
        while (true) {
            val cell = session.currentCell()
            if (cell == null) {
                DummyNpcWorldHelper.clearBridgeSession(ref, componentAccessor)
                desiredSteering.clear()
                return false
            }
            val cx = cell.x + 0.5
            val cz = cell.z + 0.5
            val cellSolid = DummyNpcWorldHelper.hasSolidSupportInColumn(chunkStore, cell.x, cell.z, footY - 2, footY + 1)
            val distSqCell = (cx - pos.x) * (cx - pos.x) + (cz - pos.z) * (cz - pos.z)
            if (cellSolid && distSqCell <= 0.14) {
                session.anchorCell = cell
                session.stepIndex++
                continue
            }
            break
        }

        val nextCell = session.currentCell() ?: run {
            DummyNpcWorldHelper.clearBridgeSession(ref, componentAccessor)
            desiredSteering.clear()
            return false
        }

        val stepDx = (nextCell.x + 0.5) - pos.x
        val stepDz = (nextCell.z + 0.5) - pos.z
        val stepDist = hypot(stepDx, stepDz)
        if (stepDist < 1e-4) {
            desiredSteering.clearTranslation()
            return true
        }

        val moveX = stepDx / stepDist
        val moveZ = stepDz / stepDist

        // Face BACKWARD (looking back toward the bridge edge behind us while sneaking backward onto nextCell)
        val backwardYaw = NPCPhysicsMath.headingFromDirection(-moveX, -moveZ, transform.rotation.yaw())
        desiredSteering.setYaw(backwardYaw)

        val cellSupported = DummyNpcWorldHelper.hasSolidSupportInColumn(
            chunkStore,
            nextCell.x,
            nextCell.z,
            footY - 2,
            footY + 1
        )
        val turnRemaining = abs(NPCPhysicsMath.turnAngle(transform.rotation.yaw(), backwardYaw))
        if (turnRemaining > 0.65) {
            desiredSteering.clearTranslation()
            return true
        }

        if (!cellSupported) {
            // Walk backward right out onto the outer block corner/lip before placing nextCell
            val anchor = session.anchorCell ?: Vector3i(MathUtil.floor(pos.x), footY - 1, MathUtil.floor(pos.z))
            val edgePoint = DummyNpcWorldHelper.computeSneakEdgePoint(anchor.x, anchor.z, nextCell.x, nextCell.z)
            val edgeDx = edgePoint.x - pos.x
            val edgeDz = edgePoint.z - pos.z
            val edgeDist = hypot(edgeDx, edgeDz)
            if (edgeDist > 0.12) {
                desiredSteering.setTranslation((edgeDx / edgeDist) * sneakSpeed, 0.0, (edgeDz / edgeDist) * sneakSpeed)
            } else {
                desiredSteering.clearTranslation()
            }
            return true
        }

        desiredSteering.setTranslation(moveX * sneakSpeed, 0.0, moveZ * sneakSpeed)
        return true
    }

    override fun deactivate(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        componentAccessor: ComponentAccessor<EntityStore>
    ) {
        super.deactivate(ref, executionSupport, componentAccessor)
        if (ref.isValid) {
            DummyNpcWorldHelper.clearBridgeSession(ref, componentAccessor)
        }
    }
}
