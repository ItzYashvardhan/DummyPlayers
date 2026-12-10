package me.justlime.dummyplayer.system

import com.hypixel.hytale.component.ArchetypeChunk
import com.hypixel.hytale.component.CommandBuffer
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.component.SystemGroup
import com.hypixel.hytale.component.dependency.Dependency
import com.hypixel.hytale.component.dependency.Order
import com.hypixel.hytale.component.dependency.SystemDependency
import com.hypixel.hytale.component.query.Query
import com.hypixel.hytale.server.core.meta.MetaKey
import com.hypixel.hytale.server.core.modules.entity.damage.Damage
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule
import com.hypixel.hytale.server.core.modules.entity.damage.DamageSystems
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.component.DummyPlayerComponent

object DummyImmuneDamageMeta {
    val IMMUNE_RECORDED_DAMAGE: MetaKey<Float> = Damage.META_REGISTRY.registerMetaObject()
}

/**
 * Filter-phase system for immune dummies:
 * records the post-mitigation hit damage and sets damage to 0 before ApplyDamage runs
 * so health stays untouched and the dummy cannot die.
 */
class DummyImmunePreApplySystem : DamageEventSystem() {
    private val query: Query<EntityStore> = Query.and(
        DummyPlayerComponent.getComponentType(),
        PlayerRef.getComponentType()
    )

    private val dependencies: Set<Dependency<EntityStore>> = setOf(
        SystemDependency(Order.AFTER, DamageSystems.ArmorDamageReduction::class.java),
        SystemDependency(Order.AFTER, DamageSystems.WieldingDamageReduction::class.java),
        SystemDependency(Order.AFTER, DamageSystems.ScaleOutgoingDamageFromEntityEffects::class.java)
    )

    override fun getGroup(): SystemGroup<EntityStore>? = DamageModule.get().filterDamageGroup

    override fun getDependencies(): Set<Dependency<EntityStore>> = dependencies

    override fun getQuery(): Query<EntityStore> = query

    override fun handle(
        index: Int,
        archetypeChunk: ArchetypeChunk<EntityStore>,
        store: Store<EntityStore>,
        commandBuffer: CommandBuffer<EntityStore>,
        damage: Damage
    ) {
        if (damage.isCancelled) return
        val dummyComp = archetypeChunk.getComponent(index, DummyPlayerComponent.getComponentType()) ?: return
        if (!dummyComp.isImmune) return

        val hitDamage = damage.amount
        if (hitDamage <= 0f) return

        dummyComp.hitCount += 1
        dummyComp.totalDamageTaken += hitDamage

        damage.putMetaObject(DummyImmuneDamageMeta.IMMUNE_RECORDED_DAMAGE, hitDamage)
        damage.amount = 0f
    }
}

/**
 * Inspect-phase system for immune dummies:
 * restores the recorded hit amount after ApplyDamage so HitAnimation, ReticleEvents,
 * EntityUIEvents (floating combat damage numbers), particles, and sounds still play.
 */
class DummyImmunePostApplySystem : DamageEventSystem() {
    private val query: Query<EntityStore> = DummyPlayerComponent.getComponentType()

    private val dependencies: Set<Dependency<EntityStore>> = setOf(
        SystemDependency(Order.BEFORE, DamageSystems.HitAnimation::class.java),
        SystemDependency(Order.BEFORE, DamageSystems.ReticleEvents::class.java),
        SystemDependency(Order.BEFORE, DamageSystems.EntityUIEvents::class.java)
    )

    override fun getGroup(): SystemGroup<EntityStore>? = DamageModule.get().inspectDamageGroup

    override fun getDependencies(): Set<Dependency<EntityStore>> = dependencies

    override fun getQuery(): Query<EntityStore> = query

    override fun handle(
        index: Int,
        archetypeChunk: ArchetypeChunk<EntityStore>,
        store: Store<EntityStore>,
        commandBuffer: CommandBuffer<EntityStore>,
        damage: Damage
    ) {
        if (damage.isCancelled) return
        val recorded = damage.getIfPresentMetaObject(DummyImmuneDamageMeta.IMMUNE_RECORDED_DAMAGE) ?: return
        damage.amount = recorded
    }
}
