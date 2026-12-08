package me.justlime.dummyplayer.system

import com.hypixel.hytale.component.ArchetypeChunk
import com.hypixel.hytale.component.CommandBuffer
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.component.dependency.Dependency
import com.hypixel.hytale.component.dependency.Order
import com.hypixel.hytale.component.dependency.SystemDependency
import com.hypixel.hytale.component.query.Query
import com.hypixel.hytale.component.system.EntityEventSystem
import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.modules.entity.component.DisplayNameComponent
import com.hypixel.hytale.server.core.modules.entity.damage.event.KillFeedEvent
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.systems.NPCSystems
import me.justlime.dummyplayer.component.DummyPlayerComponent

/** [Unaffective code]
 * Since NPC Component is cancelled the KillFeedEvent by default and currently there is no way to set custom death message this system will not work but in future it may work as their msg said : -
 * - "TODO: Allow for custom NPC death messages in the future "
 * - "Cancel the kill-feed message for NPC decedents by default "
 *
 * */
class DummyKillFeedDecedentSystem : EntityEventSystem<EntityStore, KillFeedEvent.DecedentMessage>(
    KillFeedEvent.DecedentMessage::class.java
) {
    private val query: Query<EntityStore> = Query.and(
        DummyPlayerComponent.getComponentType(),
        PlayerRef.getComponentType()
    )

    private val dependencies: Set<Dependency<EntityStore>> = setOf(
        SystemDependency(Order.AFTER, NPCSystems.KillFeedDecedentEventSystem::class.java)
    )

    override fun getQuery(): Query<EntityStore> = query

    override fun getDependencies(): Set<Dependency<EntityStore>> = dependencies

    override fun handle(
        index: Int,
        chunk: ArchetypeChunk<EntityStore>,
        store: Store<EntityStore>,
        commandBuffer: CommandBuffer<EntityStore>,
        event: KillFeedEvent.DecedentMessage
    ) {
        event.isCancelled = false
        if (event.message == null) {
            val displayName = chunk.getComponent(index, DisplayNameComponent.getComponentType())?.displayName
            val playerRef = chunk.getComponent(index, PlayerRef.getComponentType()) ?: return
            event.message = displayName ?: Message.raw(playerRef.username)
        }
    }
}