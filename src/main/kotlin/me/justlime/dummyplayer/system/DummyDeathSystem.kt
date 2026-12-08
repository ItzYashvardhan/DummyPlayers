package me.justlime.dummyplayer.system

import com.hypixel.hytale.component.CommandBuffer
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.component.query.Query
import com.hypixel.hytale.protocol.packets.interface_.KillFeedMessage
import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.modules.entity.component.DisplayNameComponent
import com.hypixel.hytale.server.core.modules.entity.damage.Damage
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems
import com.hypixel.hytale.server.core.modules.entity.damage.DeferredCorpseRemoval
import com.hypixel.hytale.server.core.modules.entity.damage.event.KillFeedEvent
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import it.unimi.dsi.fastutil.objects.ObjectArrayList
import me.justlime.dummyplayer.DummyPlayerPlugin
import me.justlime.dummyplayer.component.DummyPlayerComponent
import me.justlime.dummyplayer.component.DummyRespawnTimerComponent

class DummyDeathSystem : DeathSystems.OnDeathSystem() {

    private val query: Query<EntityStore> = Query.and(
        DummyPlayerComponent.getComponentType(),
        PlayerRef.getComponentType()
    )

    override fun getQuery(): Query<EntityStore> = query

    override fun onComponentAdded(
        ref: Ref<EntityStore>,
        component: DeathComponent,
        store: Store<EntityStore>,
        commandBuffer: CommandBuffer<EntityStore>
    ) {
        commandBuffer.tryRemoveComponent(ref, DeferredCorpseRemoval.getComponentType())

        val comp = DummyRespawnTimerComponent()
        comp.timeRemaining = DummyPlayerPlugin.instance.config.get()?.respawnTimerValue ?: 3.0f
        commandBuffer.putComponent(ref, DummyRespawnTimerComponent.getComponentType(), comp)

        sendDummyKillFeed(ref, component, store, commandBuffer)
    }

    private fun sendDummyKillFeed(
        ref: Ref<EntityStore>,
        component: DeathComponent,
        store: Store<EntityStore>,
        commandBuffer: CommandBuffer<EntityStore>
    ) {
        val deathInfo = component.deathInfo ?: return
        val world = commandBuffer.externalData.world
        val broadcastTargets = ObjectArrayList(world.playerRefs)

        // Reuse vanilla KillerMessage event so mobs (e.g. Zombie) and players resolve normally
        var killerMessage: Message? = null
        val source = deathInfo.source
        if (source is Damage.EntitySource) {
            val sourceRef = source.ref
            if (sourceRef.isValid) {
                val killerEvent = KillFeedEvent.KillerMessage(deathInfo, ref)
                store.invoke(sourceRef, killerEvent)
                if (killerEvent.isCancelled) return
                killerMessage = killerEvent.message
            }
        }

        // Build decedent message directly, bypassing NPCSystems.KillFeedDecedentEventSystem
        val displayName = store.getComponent(ref, DisplayNameComponent.getComponentType())?.displayName
        val playerRef = store.getComponent(ref, PlayerRef.getComponentType()) ?: return
        val decedentMessage = displayName ?: Message.raw(playerRef.username)

        val deathIcon = deathInfo.getIfPresentMetaObject(Damage.DEATH_ICON)
        val displayEvent = KillFeedEvent.Display(deathInfo, deathIcon, broadcastTargets)
        store.invoke(ref, displayEvent)
        if (displayEvent.isCancelled) return

        val packet = KillFeedMessage(
            killerMessage?.formattedMessage,
            decedentMessage.formattedMessage,
            displayEvent.icon
        )

        for (target in displayEvent.broadcastTargets) {
            target.packetHandler.write(packet)
        }
    }
}