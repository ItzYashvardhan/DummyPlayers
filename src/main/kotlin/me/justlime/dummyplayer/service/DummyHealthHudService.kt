package me.justlime.dummyplayer.service

import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.server.core.entity.entities.Player
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.Universe
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.components.NPCComponent
import me.justlime.dummyplayer.component.DummyPlayerComponent
import me.justlime.dummyplayer.ui.DummyHealthHud
import me.justlime.dummyplayer.ui.DummyHealthSnapshot
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object DummyHealthHudService {

    private val viewerTargets = ConcurrentHashMap<UUID, UUID>()
    private val viewerHuds = ConcurrentHashMap<UUID, DummyHealthHud>()
    private val lastSnapshots = ConcurrentHashMap<UUID, DummyHealthSnapshot>()

    fun hasWatchers(): Boolean = viewerTargets.isNotEmpty()

    fun isDummyWatched(dummyUuid: UUID): Boolean = viewerTargets.values.any { it == dummyUuid }

    fun getWatchedDummyUuid(viewerUuid: UUID): UUID? = viewerTargets[viewerUuid]

    fun showHud(viewerRef: PlayerRef, dummyRef: PlayerRef) {
        val dummyEntityRef = dummyRef.reference ?: return
        if (!dummyEntityRef.isValid) return

        val dummyWorld = dummyEntityRef.store.externalData.world
        val dummyUuid = dummyRef.uuid
        val fallbackSnapshot = DummyHealthSnapshot(
            dummyName = dummyRef.username,
            roleName = "PLAYER",
            currentHp = 100f,
            maxHp = 100f,
            isDead = false,
            isImmune = false,
            hitCount = 0,
            totalDamageTaken = 0f
        )

        val readAndShow = Runnable {
            val snapshot = readSnapshotFromRef(dummyRef, dummyEntityRef, dummyEntityRef.store) ?: fallbackSnapshot
            attachHudOnViewerWorld(viewerRef, dummyUuid, snapshot)
        }

        if (dummyWorld.isInThread) {
            readAndShow.run()
        } else {
            dummyWorld.execute(readAndShow)
        }
    }

    fun hideHud(viewerRef: PlayerRef): Boolean {
        val viewerUuid = viewerRef.uuid
        val wasActive = viewerTargets.remove(viewerUuid) != null
        viewerHuds.remove(viewerUuid)
        lastSnapshots.remove(viewerUuid)

        val viewerEntityRef = viewerRef.reference ?: return wasActive
        if (!viewerEntityRef.isValid) return wasActive

        val viewerWorld = viewerEntityRef.store.externalData.world
        val removeTask = Runnable {
            if (!viewerEntityRef.isValid) return@Runnable
            val playerComponent = viewerEntityRef.store.getComponent(viewerEntityRef, Player.getComponentType())
            playerComponent?.hudManager?.removeCustomHud(viewerRef, DummyHealthHud.KEY)
        }

        if (viewerWorld.isInThread) {
            removeTask.run()
        } else {
            viewerWorld.execute(removeTask)
        }

        return wasActive
    }

    fun cleanupViewer(viewerUuid: UUID) {
        viewerTargets.remove(viewerUuid)
        viewerHuds.remove(viewerUuid)
        lastSnapshots.remove(viewerUuid)
    }

    fun onDummyRemoved(dummyUuid: UUID) {
        val affectedViewers = viewerTargets.entries
            .filter { it.value == dummyUuid }
            .map { it.key }

        if (affectedViewers.isEmpty()) return

        affectedViewers.forEach { viewerUuid ->
            val viewerRef = Universe.get().getPlayer(viewerUuid)
            if (viewerRef != null && viewerRef.isValid) {
                hideHud(viewerRef)
            } else {
                cleanupViewer(viewerUuid)
            }
        }
    }

    fun pushSnapshot(dummyUuid: UUID, snapshot: DummyHealthSnapshot) {
        for ((viewerUuid, targetDummyUuid) in viewerTargets.entries) {
            if (targetDummyUuid != dummyUuid) continue

            val viewerRef = Universe.get().getPlayer(viewerUuid)
            if (viewerRef == null || !viewerRef.isValid) {
                cleanupViewer(viewerUuid)
                continue
            }

            if (lastSnapshots[viewerUuid] == snapshot) continue

            val hud = viewerHuds[viewerUuid] ?: continue
            lastSnapshots[viewerUuid] = snapshot
            hud.updateSnapshot(snapshot)
        }
    }

    fun readSnapshotFromRef(
        dummyPlayerRef: PlayerRef,
        entityRef: Ref<EntityStore>,
        store: Store<EntityStore>
    ): DummyHealthSnapshot? {
        if (!entityRef.isValid) return null

        val dummyComp = store.getComponent(entityRef, DummyPlayerComponent.getComponentType()) ?: return null
        val npcComp = NPCComponent.getComponentType()?.let { store.getComponent(entityRef, it) }
        val statMap = store.getComponent(entityRef, EntityStatMap.getComponentType())
        val healthStat = statMap?.get(DefaultEntityStatTypes.getHealth())
        val isDead = store.getComponent(entityRef, DeathComponent.getComponentType()) != null

        val currentHp = healthStat?.get() ?: if (isDead) 0f else 100f
        val maxHp = healthStat?.max ?: 100f
        val roleName = npcComp?.roleName?.takeIf { it.isNotBlank() } ?: "PLAYER"

        return DummyHealthSnapshot(
            dummyName = dummyPlayerRef.username,
            roleName = roleName,
            currentHp = currentHp,
            maxHp = maxHp,
            isDead = isDead,
            isImmune = dummyComp.isImmune,
            hitCount = dummyComp.hitCount,
            totalDamageTaken = dummyComp.totalDamageTaken
        )
    }

    private fun attachHudOnViewerWorld(viewerRef: PlayerRef, dummyUuid: UUID, snapshot: DummyHealthSnapshot) {
        val viewerEntityRef = viewerRef.reference ?: return
        if (!viewerEntityRef.isValid) return

        val viewerWorld = viewerEntityRef.store.externalData.world
        val attachTask = Runnable {
            if (!viewerRef.isValid || !viewerEntityRef.isValid) return@Runnable
            val store = viewerEntityRef.store
            val playerComponent = store.getComponent(viewerEntityRef, Player.getComponentType()) ?: return@Runnable

            val hud = DummyHealthHud(viewerRef, snapshot)
            viewerTargets[viewerRef.uuid] = dummyUuid
            viewerHuds[viewerRef.uuid] = hud
            lastSnapshots[viewerRef.uuid] = snapshot
            playerComponent.hudManager.addCustomHud(viewerRef, hud)
        }

        if (viewerWorld.isInThread) {
            attachTask.run()
        } else {
            viewerWorld.execute(attachTask)
        }
    }
}
