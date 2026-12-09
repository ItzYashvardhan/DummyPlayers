package me.justlime.dummyplayer.system

import com.hypixel.hytale.component.ArchetypeChunk
import com.hypixel.hytale.component.CommandBuffer
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.component.query.Query
import com.hypixel.hytale.component.system.tick.EntityTickingSystem
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.component.DummyPlayerComponent
import me.justlime.dummyplayer.component.DummyRespawnTimerComponent

class DummyRespawnTickingSystem : EntityTickingSystem<EntityStore>() {

    // Only tick entities that are Dummies, are Dead, and have our Timer
    private val query: Query<EntityStore> = Query.and(
        DummyPlayerComponent.getComponentType(),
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
        val ref = chunk.getReferenceTo(index)
        val isDead = store.getComponent(ref, DeathComponent.getComponentType()) != null
        if (!isDead) {
            commandBuffer.removeComponent(ref, DummyRespawnTimerComponent.getComponentType())
            return
        }
        val timerComponent = chunk.getComponent(index, DummyRespawnTimerComponent.getComponentType()) ?: return
        timerComponent.timeRemaining -= dt
        if (timerComponent.timeRemaining <= 0f) {
            commandBuffer.removeComponent(ref, DummyRespawnTimerComponent.getComponentType())
            commandBuffer.run { s ->
                if (ref.isValid) {
                    DeathComponent.respawn(s, ref)
                }
            }
        }
    }
}