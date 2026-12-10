package me.justlime.dummyplayer.npc.sensor

import com.google.gson.JsonElement
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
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

class BuilderSensorFindLootableChest : BuilderSensorBase() {
    private val range = DoubleHolder()
    private val yRange = DoubleHolder()

    override fun getShortDescription(): String = "Finds the closest reachable chest containing placeable blocks"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): Sensor = SensorFindLootableChest(this, builderSupport)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): Builder<Sensor> {
        getDouble(
            data,
            "Range",
            range,
            64.0,
            DoubleRangeValidator.fromExclToIncl(0.0, 256.0),
            BuilderDescriptorState.Stable,
            "Horizontal search radius for chests",
            null
        )
        getDouble(
            data,
            "MaxHeight",
            yRange,
            16.0,
            DoubleRangeValidator.fromExclToIncl(0.0, 256.0),
            BuilderDescriptorState.Stable,
            "Vertical search radius for chests",
            null
        )
        provideFeature(Feature.Position)
        return this
    }

    fun getRange(support: BuilderSupport): Double = range.get(support.executionContext)

    fun getYRange(support: BuilderSupport): Double = yRange.get(support.executionContext)
}

class SensorFindLootableChest(
    builder: BuilderSensorFindLootableChest,
    support: BuilderSupport
) : SensorBase(builder) {
    private val range = builder.getRange(support)
    private val yRange = builder.getYRange(support)
    private val positionProvider = PositionProvider()

    private var scanCooldown = 0.0
    private var cachedMatch: DummyNpcWorldHelper.ChestMatch? = null

    override fun matches(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        if (!super.matches(ref, executionSupport, dt, store)) {
            clearCached()
            return false
        }

        val transform = store.getComponent(ref, TransformComponent.getComponentType())
        if (transform == null) {
            clearCached()
            return false
        }

        // Ensure crouching & bridge state are cleared when looking for a chest to loot
        DummyNpcWorldHelper.clearBridgeSession(ref, store)

        val current = cachedMatch
        if (current != null &&
            current.blockRef.isValid &&
            DummyNpcWorldHelper.containerHasPlaceableBlock(current.containerBlock.itemContainer)
        ) {
            scanCooldown -= dt
            if (scanCooldown > 0.0) {
                return true
            }
        } else {
            clearCached()
        }

        scanCooldown = 0.25
        val world = store.externalData.world
        val match = DummyNpcWorldHelper.findClosestLootableChest(
            world = world,
            origin = transform.position,
            range = range,
            yRange = yRange,
            preferReachableOnLandmass = true
        )
        if (match == null) {
            clearCached()
            return false
        }

        cachedMatch = match
        positionProvider.setTarget(match.centerPos)
        return true
    }

    private fun clearCached() {
        cachedMatch = null
        positionProvider.clear()
    }

    override fun getSensorInfo(): InfoProvider = positionProvider
}
