package me.justlime.dummyplayer.npc.action

import com.google.gson.JsonElement
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.math.util.MathUtil
import com.hypixel.hytale.protocol.GameMode
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType
import com.hypixel.hytale.server.core.entity.entities.Player
import com.hypixel.hytale.server.core.inventory.InventoryComponent
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.modules.interaction.BlockHarvestUtils
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport
import com.hypixel.hytale.server.npc.asset.builder.Feature
import com.hypixel.hytale.server.npc.asset.builder.InstructionType
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder
import com.hypixel.hytale.server.npc.asset.builder.validators.DoubleSingleValidator
import com.hypixel.hytale.server.npc.corecomponents.ActionBase
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderActionBase
import com.hypixel.hytale.server.npc.instructions.Action
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider
import me.justlime.dummyplayer.npc.DummyNpcWorldHelper
import org.joml.Vector3d
import org.joml.Vector3i
import java.util.EnumSet

class BuilderActionPlayerDestroyBlock : BuilderActionBase() {
    private val range = DoubleHolder()
    private val harvest = BooleanHolder()
    private val softOnly = BooleanHolder()
    private val toolId = StringHolder()
    private val matchTool = BooleanHolder()
    private val damageScale = DoubleHolder()
    private val hitInterval = DoubleHolder()
    private val autoEquipBestTool = BooleanHolder()

    override fun getShortDescription(): String =
        "Damages, breaks, or harvests the sensed block using the player BlockHarvestUtils pipeline"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): Action = ActionPlayerDestroyBlock(this, builderSupport)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): BuilderActionPlayerDestroyBlock {
        getDouble(
            data,
            "Range",
            range,
            5.0,
            DoubleSingleValidator.greater0(),
            BuilderDescriptorState.Stable,
            "Maximum block break/harvest reach distance",
            null
        )
        getBoolean(
            data,
            "Harvest",
            harvest,
            false,
            BuilderDescriptorState.Stable,
            "Whether to trigger interaction-style harvest pickup instead of breaking",
            null
        )
        getBoolean(
            data,
            "SoftOnly",
            softOnly,
            false,
            BuilderDescriptorState.Stable,
            "Restrict breaking to soft-gathering blocks only",
            null
        )
        getString(
            data,
            "Tool",
            toolId,
            "",
            null,
            BuilderDescriptorState.Stable,
            "Optional tool id to break as",
            null
        )
        getBoolean(
            data,
            "MatchTool",
            matchTool,
            false,
            BuilderDescriptorState.Stable,
            "Whether the block must match the configured Tool",
            null
        )
        getDouble(
            data,
            "DamageScale",
            damageScale,
            1.0,
            DoubleSingleValidator.greater0(),
            BuilderDescriptorState.Stable,
            "Multiplier applied to block damage per hit",
            null
        )
        getDouble(
            data,
            "HitInterval",
            hitInterval,
            0.25,
            DoubleSingleValidator.greaterEqual0(),
            BuilderDescriptorState.Stable,
            "Seconds between consecutive block hits",
            null
        )
        getBoolean(
            data,
            "AutoEquipBestTool",
            autoEquipBestTool,
            true,
            BuilderDescriptorState.Stable,
            "Automatically select the best matching tool from hotbar before swinging",
            null
        )
        requireFeature(EnumSet.of(Feature.Position))
        requireInstructionType(InstructionType.NPCOnlyInstructions)
        return this
    }

    fun getRange(support: BuilderSupport): Double = range.get(support.executionContext)
    fun isHarvest(support: BuilderSupport): Boolean = harvest.get(support.executionContext)
    fun isSoftOnly(support: BuilderSupport): Boolean = softOnly.get(support.executionContext)
    fun getToolId(support: BuilderSupport): String? = toolId.get(support.executionContext)?.takeIf { it.isNotEmpty() }
    fun isMatchTool(support: BuilderSupport): Boolean = matchTool.get(support.executionContext)
    fun getDamageScale(support: BuilderSupport): Double = damageScale.get(support.executionContext)
    fun getHitInterval(support: BuilderSupport): Double = hitInterval.get(support.executionContext)
    fun isAutoEquipBestTool(support: BuilderSupport): Boolean = autoEquipBestTool.get(support.executionContext)
}

class ActionPlayerDestroyBlock(
    builder: BuilderActionPlayerDestroyBlock,
    support: BuilderSupport
) : ActionBase(builder) {
    private val range = builder.getRange(support)
    private val harvest = builder.isHarvest(support)
    private val softOnly = builder.isSoftOnly(support)
    private val toolId = builder.getToolId(support)
    private val matchTool = builder.isMatchTool(support)
    private val damageScale = builder.getDamageScale(support).toFloat()
    private val hitInterval = builder.getHitInterval(support)
    private val autoEquipBestTool = builder.isAutoEquipBestTool(support)

    private val targetVec = Vector3d()
    private var cooldownRemaining = 0.0

    override fun canExecute(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        sensorInfo: InfoProvider?,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        cooldownRemaining = (cooldownRemaining - dt).coerceAtLeast(0.0)
        if (!super.canExecute(ref, executionSupport, sensorInfo, dt, store)) return false
        if (cooldownRemaining > 0.0) return false

        val posProvider = sensorInfo?.positionProvider ?: return false
        if (!sensorInfo.hasPosition() || !posProvider.providePosition(targetVec)) return false

        val transform = store.getComponent(ref, TransformComponent.getComponentType()) ?: return false
        return transform.position.distanceSquared(targetVec) <= range * range
    }

    override fun execute(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        sensorInfo: InfoProvider?,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        super.execute(ref, executionSupport, sensorInfo, dt, store)
        val posProvider = sensorInfo?.positionProvider ?: return true
        if (!posProvider.providePosition(targetVec)) return true

        val targetX = MathUtil.floor(targetVec.x)
        val targetY = MathUtil.floor(targetVec.y)
        val targetZ = MathUtil.floor(targetVec.z)
        val targetBlock = Vector3i(targetX, targetY, targetZ)

        val world = store.externalData.world
        val chunkStore = world.chunkStore
        val chunkComponentStore = chunkStore.store
        val sectionRef = chunkStore.getChunkSectionReferenceAtBlock(targetX, targetY, targetZ) ?: return true
        if (!sectionRef.isValid) return true

        val blockSection = chunkComponentStore.getComponent(sectionRef, BlockSection.getComponentType()) ?: return true
        val blockType = BlockType.getAssetMap().getAsset(blockSection.get(targetX, targetY, targetZ)) ?: return true
        if (blockType == BlockType.EMPTY || blockType == BlockType.UNKNOWN) return true

        val worldConfig = world.gameplayConfig.worldConfig

        if (harvest) {
            if (!worldConfig.isBlockGatheringAllowed || !BlockHarvestUtils.shouldPickupByInteraction(blockType)) {
                return true
            }
            val filler = blockSection.getFiller(targetX, targetY, targetZ)
            DummyNpcWorldHelper.playDestroyBlockAnimation(ref, store, InventoryComponent.getItemInHand(store, ref))
            BlockHarvestUtils.performPickupByInteraction(
                ref,
                targetBlock,
                blockType,
                filler,
                sectionRef,
                blockSection,
                store,
                chunkComponentStore
            )
            cooldownRemaining = hitInterval
            return true
        }

        if (!worldConfig.isBlockBreakingAllowed(blockType)) return true
        if (softOnly && blockType.gathering?.isSoft != true) return true

        val heldItemStack = if (autoEquipBestTool && toolId == null) {
            DummyNpcWorldHelper.equipBestToolForBlock(ref, store, blockType)
        } else {
            InventoryComponent.getItemInHand(store, ref)
        }
        val safeDamageStack = if (heldItemStack?.item?.weapon != null || heldItemStack?.item?.builderTool != null) {
            null
        } else {
            heldItemStack
        }

        DummyNpcWorldHelper.playDestroyBlockAnimation(ref, store, safeDamageStack)

        val playerComponent = store.getComponent(ref, Player.getComponentType())
        val isCreative = playerComponent != null && playerComponent.gameMode == GameMode.Creative

        if (isCreative) {
            BlockHarvestUtils.performBlockBreak(
                ref,
                safeDamageStack,
                targetBlock,
                SetBlockSettings.NO_FIRE_ON_BREAK,
                sectionRef,
                store,
                chunkComponentStore
            )
        } else {
            BlockHarvestUtils.performBlockDamage(
                ref,
                ref,
                targetBlock,
                safeDamageStack,
                null,
                toolId,
                matchTool,
                damageScale,
                SetBlockSettings.NONE,
                false,
                sectionRef,
                store,
                chunkComponentStore
            )
        }

        cooldownRemaining = hitInterval
        return true
    }
}
