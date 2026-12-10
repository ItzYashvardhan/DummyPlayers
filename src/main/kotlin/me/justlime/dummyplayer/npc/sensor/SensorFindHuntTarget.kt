package me.justlime.dummyplayer.npc.sensor

import com.google.gson.JsonElement
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport
import com.hypixel.hytale.server.npc.asset.builder.Feature
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder
import com.hypixel.hytale.server.npc.asset.builder.validators.DoubleSingleValidator
import com.hypixel.hytale.server.npc.corecomponents.SensorBase
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderSensorBase
import com.hypixel.hytale.server.npc.components.NPCComponent
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport
import com.hypixel.hytale.server.npc.instructions.Sensor
import com.hypixel.hytale.server.npc.sensorinfo.EntityPositionProvider
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider
import me.justlime.dummyplayer.npc.DummyNpcWorldHelper

class BuilderSensorFindHuntTarget : BuilderSensorBase() {
    private val range = DoubleHolder()
    private val minRange = DoubleHolder()
    private val targetPlayers = BooleanHolder()
    private val targetNPCs = BooleanHolder()
    private val ignoreOwnRole = BooleanHolder()
    private val requireLineOfSight = BooleanHolder()

    override fun getShortDescription(): String =
        "Finds the nearest living player or NPC entity within range (default 4 chunks = 128 blocks)"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): Sensor = SensorFindHuntTarget(this, builderSupport)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): BuilderSensorFindHuntTarget {
        getDouble(
            data,
            "Range",
            range,
            128.0,
            DoubleSingleValidator.greater0(),
            BuilderDescriptorState.Stable,
            "Maximum hunt detection range (128 = 4 chunks)",
            null
        )
        getDouble(
            data,
            "MinRange",
            minRange,
            0.0,
            DoubleSingleValidator.greaterEqual0(),
            BuilderDescriptorState.Stable,
            "Minimum distance to match target",
            null
        )
        getBoolean(
            data,
            "TargetPlayers",
            targetPlayers,
            true,
            BuilderDescriptorState.Stable,
            "Whether players can be targeted",
            null
        )
        getBoolean(
            data,
            "TargetNPCs",
            targetNPCs,
            true,
            BuilderDescriptorState.Stable,
            "Whether NPCs/mobs can be targeted",
            null
        )
        getBoolean(
            data,
            "IgnoreOwnRole",
            ignoreOwnRole,
            true,
            BuilderDescriptorState.Stable,
            "Whether to ignore other NPCs sharing this role",
            null
        )
        getBoolean(
            data,
            "RequireLineOfSight",
            requireLineOfSight,
            false,
            BuilderDescriptorState.Stable,
            "Require unobstructed line of sight to target",
            null
        )
        provideFeature(Feature.LiveEntity)
        provideFeature(Feature.AnyPosition)
        return this
    }

    fun getRange(support: BuilderSupport): Double = range.get(support.executionContext)

    fun getMinRange(support: BuilderSupport): Double = minRange.get(support.executionContext)

    fun isTargetPlayers(support: BuilderSupport): Boolean = targetPlayers.get(support.executionContext)

    fun isTargetNPCs(support: BuilderSupport): Boolean = targetNPCs.get(support.executionContext)

    fun isIgnoreOwnRole(support: BuilderSupport): Boolean = ignoreOwnRole.get(support.executionContext)

    fun isRequireLineOfSight(support: BuilderSupport): Boolean = requireLineOfSight.get(support.executionContext)
}

class SensorFindHuntTarget(
    builder: BuilderSensorFindHuntTarget,
    support: BuilderSupport
) : SensorBase(builder) {
    private val range = builder.getRange(support)
    private val minRange = builder.getMinRange(support)
    private val targetPlayers = builder.isTargetPlayers(support)
    private val targetNPCs = builder.isTargetNPCs(support)
    private val ignoreOwnRole = builder.isIgnoreOwnRole(support)
    private val requireLineOfSight = builder.isRequireLineOfSight(support)
    private val positionProvider = EntityPositionProvider()

    override fun registerWithSupport(executionSupport: ExecutionSupport) {
        super.registerWithSupport(executionSupport)
        if (targetPlayers) {
            executionSupport.positionCache.requirePlayerDistanceSorted(range)
        }
        if (targetNPCs) {
            executionSupport.positionCache.requireEntityDistanceSorted(range)
        }
    }

    override fun matches(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        if (!super.matches(ref, executionSupport, dt, store)) {
            positionProvider.clear()
            return false
        }

        val selfTransform = store.getComponent(ref, TransformComponent.getComponentType())
        if (selfTransform == null) {
            positionProvider.clear()
            return false
        }

        val ownRoleIndex = executionSupport.roleIndex
        val posCache = executionSupport.positionCache
        val selfPos = selfTransform.position

        val closestPlayer = if (targetPlayers) {
            posCache.getClosestPlayerInRange(minRange, range, { candidate ->
                DummyNpcWorldHelper.isValidHuntTarget(ref, candidate, store, targetPlayers = true, targetNPCs = false) &&
                    (!requireLineOfSight || posCache.hasLineOfSight(ref, candidate, store))
            }, store)
        } else {
            null
        }

        val closestNpc = if (targetNPCs) {
            posCache.getClosestNPCInRange(minRange, range, { candidate ->
                if (!DummyNpcWorldHelper.isValidHuntTarget(ref, candidate, store, targetPlayers = false, targetNPCs = true)) {
                    false
                } else if (ignoreOwnRole) {
                    val npcType = NPCComponent.getComponentType()
                    val npc = if (npcType != null) store.getComponent(candidate, npcType) else null
                    npc != null && npc.roleIndex != ownRoleIndex &&
                        (!requireLineOfSight || posCache.hasLineOfSight(ref, candidate, store))
                } else {
                    !requireLineOfSight || posCache.hasLineOfSight(ref, candidate, store)
                }
            }, store)
        } else {
            null
        }

        val bestTarget: Ref<EntityStore>? = when {
            closestPlayer != null && closestNpc != null -> {
                val pPos = store.getComponent(closestPlayer, TransformComponent.getComponentType())?.position
                val nPos = store.getComponent(closestNpc, TransformComponent.getComponentType())?.position
                when {
                    pPos == null -> closestNpc
                    nPos == null -> closestPlayer
                    selfPos.distanceSquared(pPos) <= selfPos.distanceSquared(nPos) -> closestPlayer
                    else -> closestNpc
                }
            }
            closestPlayer != null -> closestPlayer
            else -> closestNpc
        }

        if (bestTarget == null || positionProvider.setTarget(bestTarget, store) == null) {
            positionProvider.clear()
            return false
        }

        return true
    }

    override fun getSensorInfo(): InfoProvider = positionProvider

    override fun done() {
        positionProvider.clear()
    }
}
