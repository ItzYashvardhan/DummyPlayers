package me.justlime.dummyplayer.npc.sensor

import com.google.gson.JsonElement
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.math.util.MathUtil
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.asset.builder.Builder
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport
import com.hypixel.hytale.server.npc.asset.builder.Feature
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder
import com.hypixel.hytale.server.npc.asset.builder.validators.DoubleRangeValidator
import com.hypixel.hytale.server.npc.corecomponents.SensorBase
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderSensorBase
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport
import com.hypixel.hytale.server.npc.instructions.Sensor
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider
import com.hypixel.hytale.server.npc.sensorinfo.PositionProvider
import me.justlime.dummyplayer.npc.DummyNpcWorldHelper
import org.joml.Vector3d

class BuilderSensorFindIsland : BuilderSensorBase() {
    private val range = DoubleHolder()
    private val yRange = DoubleHolder()

    override fun getShortDescription(): String = "Finds the closest unvisited island across void and locks until connected"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): Sensor = SensorFindIsland(this, builderSupport)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): Builder<Sensor> {
        getDouble(
            data,
            "Range",
            range,
            48.0,
            DoubleRangeValidator.fromExclToIncl(0.0, 256.0),
            BuilderDescriptorState.Stable,
            "Horizontal search radius for another island",
            null
        )
        getDouble(
            data,
            "MaxHeight",
            yRange,
            12.0,
            DoubleRangeValidator.fromExclToIncl(0.0, 256.0),
            BuilderDescriptorState.Stable,
            "Maximum vertical height difference to target island",
            null
        )
        provideFeature(Feature.Position)
        return this
    }

    fun getRange(support: BuilderSupport): Double = range.get(support.executionContext)

    fun getYRange(support: BuilderSupport): Double = yRange.get(support.executionContext)
}

class SensorFindIsland(
    builder: BuilderSensorFindIsland,
    support: BuilderSupport
) : SensorBase(builder) {
    private val range = builder.getRange(support)
    private val yRange = builder.getYRange(support)
    private val positionProvider = PositionProvider()

    override fun matches(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        if (!super.matches(ref, executionSupport, dt, store)) {
            resetTarget(ref, store)
            return false
        }

        val transform = store.getComponent(ref, TransformComponent.getComponentType())
        val memory = DummyNpcWorldHelper.getIslandMemory(ref, store)
        if (transform == null || memory == null) {
            resetTarget(ref, store)
            return false
        }

        val pos = transform.position
        val world = store.externalData.world

        if (memory.visitedAnchors.isEmpty()) {
            memory.visitedAnchors.add(Vector3d(pos.x, pos.y, pos.z))
        }

        val currentLocked = memory.lockedTarget
        if (currentLocked != null) {
            val dx = currentLocked.x - pos.x
            val dz = currentLocked.z - pos.z
            val distSqXZ = dx * dx + dz * dz

            memory.scanCooldown -= dt
            if (distSqXZ <= 2.25) {
                memory.visitedAnchors.add(Vector3d(currentLocked))
                resetTarget(ref, store)
                return false
            }

            if (memory.scanCooldown > 0.0) {
                positionProvider.setTarget(currentLocked)
                return true
            }
            memory.scanCooldown = 0.35

            val landmass = DummyNpcWorldHelper.computeConnectedLandmass(world, pos, range)
            val tx = MathUtil.floor(currentLocked.x)
            val tz = MathUtil.floor(currentLocked.z)
            val ty = MathUtil.floor(currentLocked.y) - 1
            val stillStandable = DummyNpcWorldHelper.findStandableNear(world.chunkStore, tx, tz, ty, -2, 2) != null
            val alreadyConnected = landmass.columns.contains(DummyNpcWorldHelper.packColumn(tx, tz))

            if (stillStandable && !alreadyConnected) {
                positionProvider.setTarget(currentLocked)
                return true
            }

            if (alreadyConnected) {
                memory.visitedAnchors.add(Vector3d(currentLocked))
            }
            resetTarget(ref, store)
        }

        memory.scanCooldown -= dt
        if (memory.scanCooldown > 0.0) {
            return false
        }
        memory.scanCooldown = 0.35

        val target = DummyNpcWorldHelper.findDisconnectedIslandTarget(
            world = world,
            origin = pos,
            range = range,
            yRange = yRange,
            visitedAnchors = memory.visitedAnchors
        )
        if (target == null) {
            resetTarget(ref, store)
            return false
        }

        memory.lockedTarget = target
        positionProvider.setTarget(target)
        return true
    }

    private fun resetTarget(ref: Ref<EntityStore>, store: Store<EntityStore>) {
        DummyNpcWorldHelper.getIslandMemory(ref, store)?.lockedTarget = null
        positionProvider.clear()
        DummyNpcWorldHelper.clearBridgeSession(ref, store)
    }

    override fun getSensorInfo(): InfoProvider = positionProvider
}
