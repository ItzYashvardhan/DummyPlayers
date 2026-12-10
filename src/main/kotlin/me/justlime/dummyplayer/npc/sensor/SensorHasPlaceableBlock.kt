package me.justlime.dummyplayer.npc.sensor

import com.google.gson.JsonElement
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.asset.builder.Builder
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport
import com.hypixel.hytale.server.npc.corecomponents.SensorBase
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderSensorBase
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport
import com.hypixel.hytale.server.npc.instructions.Sensor
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider
import me.justlime.dummyplayer.npc.DummyNpcWorldHelper

class BuilderSensorHasPlaceableBlock : BuilderSensorBase() {
    override fun getShortDescription(): String = "Checks whether the entity carries a placeable solid block item"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): Sensor = SensorHasPlaceableBlock(this)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): Builder<Sensor> = this
}

class SensorHasPlaceableBlock(builder: BuilderSensorHasPlaceableBlock) : SensorBase(builder) {
    override fun matches(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        return super.matches(ref, executionSupport, dt, store) && DummyNpcWorldHelper.hasPlaceableSolidBlock(ref, store)
    }

    override fun getSensorInfo(): InfoProvider? = null
}
