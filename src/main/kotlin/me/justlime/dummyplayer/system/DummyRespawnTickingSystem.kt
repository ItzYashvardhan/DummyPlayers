package me.justlime.dummyplayer.system

import com.hypixel.hytale.component.ArchetypeChunk
import com.hypixel.hytale.component.CommandBuffer
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.component.query.Query
import com.hypixel.hytale.component.system.tick.EntityTickingSystem
import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent
import com.hypixel.hytale.server.core.universe.Universe
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.component.DummyPlayerComponent
import me.justlime.dummyplayer.component.DummyRespawnTimerComponent

class DummyRespawnTickingSystem : EntityTickingSystem<EntityStore>() {

    // Only tick entities that are Dummies, are Dead, and have our Timer
    private val query: Query<EntityStore> = Query.and(
        DummyPlayerComponent.getComponentType(),
        DeathComponent.getComponentType(),
        DummyRespawnTimerComponent.getComponentType()
    )

    override fun getQuery(): Query<EntityStore> = query

    override fun tick(
        dt: Float,
        index: Int,
        chunk: ArchetypeChunk<EntityStore>,
        store: Store<EntityStore>,
        commandBuffer: CommandBuffer<EntityStore>
    ) {
        val timerComponent = chunk.getComponent(index, DummyRespawnTimerComponent.getComponentType())
        timerComponent?.timeRemaining -= dt
        timerComponent?.timeRemaining?.let {
            if (it <= 0) {
                val ref = chunk.getReferenceTo(index)
                commandBuffer.removeComponent(ref, DummyRespawnTimerComponent.getComponentType())
                DeathComponent.respawn(store, ref)
            }
        }
    }
}