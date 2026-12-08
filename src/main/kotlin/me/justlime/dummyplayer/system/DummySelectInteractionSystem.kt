package me.justlime.dummyplayer.system

import com.hypixel.hytale.assetstore.map.AssetMapWithIndexes
import com.hypixel.hytale.codec.ExtraInfo
import com.hypixel.hytale.component.ArchetypeChunk
import com.hypixel.hytale.component.CommandBuffer
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.component.dependency.Dependency
import com.hypixel.hytale.component.dependency.Order
import com.hypixel.hytale.component.dependency.SystemDependency
import com.hypixel.hytale.component.query.Query
import com.hypixel.hytale.component.system.EntityEventSystem
import com.hypixel.hytale.component.system.tick.EntityTickingSystem
import com.hypixel.hytale.protocol.InteractionState
import com.hypixel.hytale.protocol.SelectedHitEntity
import com.hypixel.hytale.server.core.entity.InteractionChain
import com.hypixel.hytale.server.core.entity.InteractionEntry
import com.hypixel.hytale.server.core.meta.MetaKey
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId
import com.hypixel.hytale.server.core.modules.interaction.InteractionModule
import com.hypixel.hytale.server.core.modules.interaction.event.InteractionChainStartEvent
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.none.SelectInteraction
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.selector.Selector
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.selector.SelectorType
import com.hypixel.hytale.server.core.modules.interaction.system.InteractionSystems
import com.hypixel.hytale.server.core.modules.projectile.component.ImpactModifiers
import com.hypixel.hytale.server.core.modules.projectile.system.AbilityCastSnapshotSystem
import com.hypixel.hytale.server.core.modules.time.TimeResource
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.core.util.PositionUtil
import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import it.unimi.dsi.fastutil.ints.IntSet
import me.justlime.dummyplayer.component.DummyPlayerComponent
import org.bson.BsonDocument
import org.joml.Vector3f
import org.joml.Vector4d
import java.util.Collections
import java.util.WeakHashMap

internal object DummySelectHelper {

    private lateinit var mirrorSelectorKey: MetaKey<Selector?>
    private lateinit var recordedHitIdsKey: MetaKey<IntSet>

    private val selectorTypeCache: MutableMap<SelectInteraction, SelectorType> =
        Collections.synchronizedMap(WeakHashMap())

    /**
     * Registers MetaKeys eagerly on the server main thread during plugin setup.
     */
    fun init() {
        if (!::mirrorSelectorKey.isInitialized) {
            mirrorSelectorKey = Interaction.META_REGISTRY.registerMetaObject()
        }
        if (!::recordedHitIdsKey.isInitialized) {
            recordedHitIdsKey = Interaction.META_REGISTRY.registerMetaObject { IntOpenHashSet() }
        }
    }

    fun processChainTree(
        chain: InteractionChain,
        commandBuffer: CommandBuffer<EntityStore>,
        dt: Float,
        isChainStart: Boolean
    ) {
        for (fork in chain.forkedChains.values) {
            processChainTree(fork, commandBuffer, dt, false)
        }

        if (chain.wasPreTicked() || chain.serverState != InteractionState.NotFinished) {
            return
        }

        val root = chain.rootInteraction ?: return
        val opCounter = chain.operationCounter
        if (opCounter >= root.operationMax) return

        val op = root.getOperation(opCounter)?.innerOperation as? SelectInteraction ?: return
        val opIndex = chain.operationIndex
        val entry: InteractionEntry = if (isChainStart) {
            chain.getOrCreateInteractionEntry(opIndex)
        } else {
            chain.getInteraction(opIndex) ?: return
        }

        val packet = op.toPacket() as? com.hypixel.hytale.protocol.SelectInteraction ?: return
        val checksEntities = packet.hitEntity != AssetMapWithIndexes.NOT_FOUND || packet.hitEntityRules != null
        if (!checksEntities) return

        val selectorType = resolveSelectorType(op) ?: return
        val context = chain.context
        val actingRef = context.entity
        if (!actingRef.isValid) return

        val attackerTransform = commandBuffer.getComponent(actingRef, TransformComponent.getComponentType()) ?: return

        val metaStore = entry.metaStore
        var mirrorSelector = metaStore.getIfPresentMetaObject(mirrorSelectorKey)
        if (mirrorSelector == null) {
            mirrorSelector = selectorType.newSelector()
            val impactModifiers = ImpactModifiers.resolve(context, actingRef, commandBuffer)
            mirrorSelector.setAbilityAttributes(impactModifiers?.attributes)
            metaStore.putMetaObject(mirrorSelectorKey, mirrorSelector)
        }

        val dilation = commandBuffer.getResource(TimeResource.getResourceType()).timeDilationModifier
        val runTime = op.runTime
        val upcomingTime = if (isChainStart) {
            chain.timeShift * dilation
        } else {
            entry.serverState.progress + dt * dilation
        }

        mirrorSelector.tick(commandBuffer, actingRef, minOf(upcomingTime, runTime), runTime)

        val recordedIds = metaStore.getMetaObject(recordedHitIdsKey)
        val simState = entry.simulationState
        val accumulated = ArrayList<SelectedHitEntity>()
        simState.hitEntities?.let { existing ->
            Collections.addAll(accumulated, *existing)
        }

        val ignoreOwner = packet.ignoreOwner
        val owningEntity = context.owningEntity

        mirrorSelector.selectTargetEntities(
            commandBuffer,
            actingRef,
            { targetRef: Ref<EntityStore>, hit: Vector4d ->
                if (!targetRef.isValid) return@selectTargetEntities
                val networkIdComp = commandBuffer.getComponent(targetRef, NetworkId.getComponentType())
                    ?: return@selectTargetEntities
                val targetNetId = networkIdComp.id
                if (!recordedIds.add(targetNetId)) return@selectTargetEntities

                val targetTransform = commandBuffer.getComponent(targetRef, TransformComponent.getComponentType())
                    ?: return@selectTargetEntities

                accumulated.add(
                    SelectedHitEntity(
                        targetNetId,
                        Vector3f(hit.x.toFloat(), hit.y.toFloat(), hit.z.toFloat()),
                        PositionUtil.toPositionPacket(targetTransform.position),
                        PositionUtil.toDirectionPacket(targetTransform.rotation)
                    )
                )
            },
            { candidate: Ref<EntityStore> ->
                candidate != actingRef && !(ignoreOwner && candidate == owningEntity)
            }
        )

        if (accumulated.isNotEmpty() || simState.attackerPos == null || simState.attackerRot == null) {
            simState.attackerPos = PositionUtil.toPositionPacket(attackerTransform.position)
            simState.attackerRot = PositionUtil.toDirectionPacket(attackerTransform.rotation)
        }
        if (accumulated.isNotEmpty()) {
            simState.hitEntities = accumulated.toTypedArray()
        }
    }

    private fun resolveSelectorType(selectInteraction: SelectInteraction): SelectorType? {
        selectorTypeCache[selectInteraction]?.let { return it }

        val field = SelectInteraction.CODEC.entries["Selector"]?.lastOrNull() ?: return null
        val extraInfo = ExtraInfo()
        val doc = BsonDocument()
        field.encode(doc, selectInteraction, extraInfo)
        val selectorBson = doc["Selector"] ?: return null
        val decoded = SelectorType.CODEC.decode(selectorBson, extraInfo) ?: return null

        selectorTypeCache[selectInteraction] = decoded
        return decoded
    }
}

class DummySelectInteractionSystem : EntityTickingSystem<EntityStore>() {

    private val dummyType = DummyPlayerComponent.getComponentType()
    private val interactionManagerType = InteractionModule.get().interactionManagerComponent
    private val query: Query<EntityStore> = Query.and(dummyType, interactionManagerType)
    private val dependencies: Set<Dependency<EntityStore>> = setOf(
        SystemDependency(Order.BEFORE, InteractionSystems.TickInteractionManagerSystem::class.java)
    )

    override fun getQuery(): Query<EntityStore> = query

    override fun getGroup() = DamageModule.get().gatherDamageGroup

    override fun getDependencies(): Set<Dependency<EntityStore>> = dependencies

    override fun tick(
        dt: Float,
        index: Int,
        archetypeChunk: ArchetypeChunk<EntityStore>,
        store: Store<EntityStore>,
        commandBuffer: CommandBuffer<EntityStore>
    ) {
        if (SelectInteraction.SNAPSHOT_SOURCE != SelectInteraction.SnapshotSource.CLIENT) return

        val manager = archetypeChunk.getComponent(index, interactionManagerType) ?: return
        if (manager.chains.isEmpty()) return

        for (chain in manager.chains.values) {
            DummySelectHelper.processChainTree(chain, commandBuffer, dt, false)
        }
    }
}

class DummyChainStartSelectSystem : EntityEventSystem<EntityStore, InteractionChainStartEvent>(
    InteractionChainStartEvent::class.java
) {

    private val query: Query<EntityStore> = Query.and(
        DummyPlayerComponent.getComponentType(),
        InteractionModule.get().interactionManagerComponent
    )
    private val dependencies: Set<Dependency<EntityStore>> = setOf(
        SystemDependency(Order.AFTER, AbilityCastSnapshotSystem::class.java)
    )

    override fun getQuery(): Query<EntityStore> = query

    override fun getDependencies(): Set<Dependency<EntityStore>> = dependencies

    override fun handle(
        index: Int,
        archetypeChunk: ArchetypeChunk<EntityStore>,
        store: Store<EntityStore>,
        commandBuffer: CommandBuffer<EntityStore>,
        event: InteractionChainStartEvent
    ) {
        if (SelectInteraction.SNAPSHOT_SOURCE != SelectInteraction.SnapshotSource.CLIENT) return

        DummySelectHelper.processChainTree(event.chain, commandBuffer, 0f, true)
    }
}
