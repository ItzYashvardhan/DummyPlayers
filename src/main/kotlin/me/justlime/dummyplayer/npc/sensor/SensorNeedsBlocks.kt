package me.justlime.dummyplayer.npc.sensor

import com.google.gson.JsonElement
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport
import com.hypixel.hytale.server.npc.corecomponents.SensorBase
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderSensorBase
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport
import com.hypixel.hytale.server.npc.instructions.Sensor
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider
import me.justlime.dummyplayer.npc.DummyNpcWorldHelper
import me.justlime.dummyplayer.npc.VoxelPathfinder

class BuilderSensorNeedsBlocks : BuilderSensorBase() {
    override fun getShortDescription(): String =
        "Matches when SmartPath requires building blocks and keeps looting until a reserve stack is gathered or chests are empty"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): Sensor = SensorNeedsBlocks(this)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): BuilderSensorNeedsBlocks = this
}

class SensorNeedsBlocks(builder: BuilderSensorNeedsBlocks) : SensorBase(builder) {
    companion object {
        private const val TRIGGER_MIN_BLOCKS = 4
        private const val RESERVE_TARGET_BLOCKS = 24
    }

    override fun matches(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        if (!super.matches(ref, executionSupport, dt, store)) return false
        val session = VoxelPathfinder.getSession(ref, store) ?: return false
        val blockCount = DummyNpcWorldHelper.countPlaceableSolidBlocks(ref, store)

        if (session.isLootingBlocks) {
            if (blockCount >= RESERVE_TARGET_BLOCKS) {
                session.isLootingBlocks = false
                session.needsBlocksForPath = false
                return false
            }
            val transform = store.getComponent(ref, TransformComponent.getComponentType())
            val world = store.externalData.world
            val moreChestBlocksExist = transform != null && DummyNpcWorldHelper.findClosestLootableChest(
                world = world,
                origin = transform.position,
                range = 48.0,
                yRange = 16.0,
                preferReachableOnLandmass = true
            ) != null
            if (!moreChestBlocksExist) {
                session.isLootingBlocks = false
                session.needsBlocksForPath = false
                return false
            }
            return true
        }

        if (session.needsBlocksForPath && blockCount < RESERVE_TARGET_BLOCKS) {
            val transform = store.getComponent(ref, TransformComponent.getComponentType())
            val world = store.externalData.world
            val hasChest = transform != null && DummyNpcWorldHelper.findClosestLootableChest(
                world = world,
                origin = transform.position,
                range = 48.0,
                yRange = 16.0,
                preferReachableOnLandmass = true
            ) != null
            if (hasChest) {
                session.isLootingBlocks = true
                return true
            }
            session.needsBlocksForPath = false
            return false
        }

        if (blockCount >= RESERVE_TARGET_BLOCKS || !session.needsBlocksForPath) {
            session.needsBlocksForPath = false
        }
        return false
    }

    override fun getSensorInfo(): InfoProvider? = null
}
