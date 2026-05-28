package me.justlime.dummyplayer.component

import com.hypixel.hytale.component.Component
import com.hypixel.hytale.component.ComponentType
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.DummyPlayerPlugin

class DummyRespawnTimerComponent : Component<EntityStore> {

    var timeRemaining: Float = 0f
    companion object {
        fun getComponentType(): ComponentType<EntityStore, DummyRespawnTimerComponent> {
            return DummyPlayerPlugin.get().dummyRespawnTimerComponentType
        }
    }

    override fun clone(): Component<EntityStore> {
        val copy = DummyRespawnTimerComponent()
        copy.timeRemaining = timeRemaining
        return copy
    }
}