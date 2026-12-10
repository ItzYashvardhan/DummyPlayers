package me.justlime.dummyplayer.system

import com.hypixel.hytale.component.ArchetypeChunk
import com.hypixel.hytale.component.CommandBuffer
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.component.query.Query
import com.hypixel.hytale.component.system.tick.EntityTickingSystem
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.component.DummyPlayerComponent
import me.justlime.dummyplayer.service.DummyHealthHudService

class DummyHealthHudTickSystem : EntityTickingSystem<EntityStore>() {

    private val query: Query<EntityStore> = Query.and(
        DummyPlayerComponent.getComponentType(),
        PlayerRef.getComponentType()
    )

    override fun getQuery(): Query<EntityStore> = query

    override fun tick(
        dt: Float,
        index: Int,
        chunk: ArchetypeChunk<EntityStore>,
        store: Store<EntityStore>,
        commandBuffer: CommandBuffer<EntityStore>
    ) {
        if (!DummyHealthHudService.hasWatchers()) return

        val playerRef = chunk.getComponent(index, PlayerRef.getComponentType()) ?: return
        val dummyUuid = playerRef.uuid
        if (!DummyHealthHudService.isDummyWatched(dummyUuid)) return

        val entityRef = chunk.getReferenceTo(index)
        val snapshot = DummyHealthHudService.readSnapshotFromRef(playerRef, entityRef, store) ?: return
        DummyHealthHudService.pushSnapshot(dummyUuid, snapshot)
    }
}
