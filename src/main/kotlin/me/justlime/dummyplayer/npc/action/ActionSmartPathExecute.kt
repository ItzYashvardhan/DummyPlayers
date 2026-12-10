package me.justlime.dummyplayer.npc.action

import com.google.gson.JsonElement
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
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
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder
import com.hypixel.hytale.server.npc.asset.builder.validators.DoubleSingleValidator
import com.hypixel.hytale.server.npc.corecomponents.ActionBase
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderActionBase
import com.hypixel.hytale.server.npc.instructions.Action
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider
import me.justlime.dummyplayer.npc.DummyNpcWorldHelper
import me.justlime.dummyplayer.npc.VoxelPathfinder

class BuilderActionSmartPathExecute : BuilderActionBase() {
    private val placeInterval = DoubleHolder()
    private val hitInterval = DoubleHolder()
    private val damageScale = DoubleHolder()
    private val autoEquipBestTool = BooleanHolder()

    override fun getShortDescription(): String =
        "Executes sneak-bridge block placement and obstacle breaking for active SmartPath steps with player animations"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): Action = ActionSmartPathExecute(this, builderSupport)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): BuilderActionSmartPathExecute {
        getDouble(
            data,
            "PlaceInterval",
            placeInterval,
            0.18,
            DoubleSingleValidator.greater0(),
            BuilderDescriptorState.Stable,
            "Minimum seconds between bridge block placements",
            null
        )
        getDouble(
            data,
            "HitInterval",
            hitInterval,
            0.22,
            DoubleSingleValidator.greater0(),
            BuilderDescriptorState.Stable,
            "Seconds between block break hits",
            null
        )
        getDouble(
            data,
            "DamageScale",
            damageScale,
            1.0,
            DoubleSingleValidator.greater0(),
            BuilderDescriptorState.Stable,
            "Block damage multiplier passed to BlockHarvestUtils.performBlockDamage",
            null
        )
        getBoolean(
            data,
            "AutoEquipBestTool",
            autoEquipBestTool,
            true,
            BuilderDescriptorState.Stable,
            "Automatically equip the best matching hotbar tool while breaking",
            null
        )
        return this
    }

    fun getPlaceInterval(support: BuilderSupport): Double = placeInterval.get(support.executionContext)

    fun getHitInterval(support: BuilderSupport): Double = hitInterval.get(support.executionContext)

    fun getDamageScale(support: BuilderSupport): Double = damageScale.get(support.executionContext)

    fun isAutoEquipBestTool(support: BuilderSupport): Boolean = autoEquipBestTool.get(support.executionContext)
}

class ActionSmartPathExecute(
    builder: BuilderActionSmartPathExecute,
    support: BuilderSupport
) : ActionBase(builder) {
    private val placeInterval = builder.getPlaceInterval(support)
    private val hitInterval = builder.getHitInterval(support)
    private val damageScale = builder.getDamageScale(support).toFloat()
    private val autoEquipBestTool = builder.isAutoEquipBestTool(support)

    override fun canExecute(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        sensorInfo: InfoProvider?,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        if (!super.canExecute(ref, executionSupport, sensorInfo, dt, store)) return false
        val session = VoxelPathfinder.getSession(ref, store) ?: return false
        val step = session.currentStep() ?: return false
        return when (step.type) {
            VoxelPathfinder.StepType.BRIDGE -> session.bridgeCooldown <= 0.0 && step.auxBlock != null
            VoxelPathfinder.StepType.BREAK -> session.breakCooldown <= 0.0 && (step.auxBlock != null || step.auxBlock2 != null)
            else -> false
        }
    }

    override fun execute(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        sensorInfo: InfoProvider?,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        super.execute(ref, executionSupport, sensorInfo, dt, store)
        val session = VoxelPathfinder.getSession(ref, store) ?: return true
        val step = session.currentStep() ?: return true
        val transform = store.getComponent(ref, TransformComponent.getComponentType()) ?: return true
        val pos = transform.position
        val world = store.externalData.world
        val chunkStore = world.chunkStore

        when (step.type) {
            VoxelPathfinder.StepType.BRIDGE -> {
                val block = step.auxBlock ?: return true
                val isPillarUp = step.destX == step.anchorX && step.destZ == step.anchorZ && step.destFootY > step.anchorFootY
                if (isPillarUp) {
                    // Pillar-up places strictly below feet while rising cleanly above block.y + 1.0
                    if (session.jumpLaunched && pos.y >= block.y + 1.02 &&
                        DummyNpcWorldHelper.isPassableAt(chunkStore, block.x, block.y, block.z)
                    ) {
                        if (DummyNpcWorldHelper.placeBlockLikePlayer(ref, store, block.x, block.y, block.z)) {
                            DummyNpcWorldHelper.playPlaceBlockAnimation(ref, store)
                            session.bridgeCooldown = placeInterval
                        }
                    }
                    return true
                }

                // Strictly abort block placement when falling / airborne (e.g. ground underneath destroyed)
                if (!DummyNpcWorldHelper.isDummyOnSolidGround(ref, store)) {
                    session.invalidatePath()
                    DummyNpcWorldHelper.setCrouching(ref, store, false)
                    return true
                }

                if (!DummyNpcWorldHelper.isPassableAt(chunkStore, block.x, block.y, block.z)) return true

                val isStaircaseUp = step.destFootY > step.anchorFootY
                if (isStaircaseUp) {
                    // For knee-level staircase placement, stand inside anchor so dummy's hitbox doesn't block BlockPlaceUtils
                    val adx = (step.anchorX + 0.5) - pos.x
                    val adz = (step.anchorZ + 0.5) - pos.z
                    if (adx * adx + adz * adz <= 0.16) {
                        if (DummyNpcWorldHelper.placeBlockLikePlayer(ref, store, block.x, block.y, block.z)) {
                            DummyNpcWorldHelper.playPlaceBlockAnimation(ref, store)
                            session.bridgeCooldown = placeInterval
                        }
                    }
                    return true
                }

                // Require crouching near the outer block lip/corner before placing flat bridge block
                val dx = (block.x + 0.5) - pos.x
                val dz = (block.z + 0.5) - pos.z
                if (dx * dx + dz * dz <= 0.95) {
                    if (DummyNpcWorldHelper.placeBlockLikePlayer(ref, store, block.x, block.y, block.z)) {
                        DummyNpcWorldHelper.playPlaceBlockAnimation(ref, store)
                        session.bridgeCooldown = placeInterval
                    }
                }
            }

            VoxelPathfinder.StepType.BREAK -> {
                val b1 = step.auxBlock
                val b2 = step.auxBlock2
                val targetBlock = when {
                    b1 != null && !DummyNpcWorldHelper.isPassableAt(chunkStore, b1.x, b1.y, b1.z) -> b1
                    b2 != null && !DummyNpcWorldHelper.isPassableAt(chunkStore, b2.x, b2.y, b2.z) -> b2
                    else -> return true
                }

                val distSq = pos.distanceSquared(targetBlock.x + 0.5, targetBlock.y + 0.5, targetBlock.z + 0.5)
                if (distSq > 20.25) return true

                val chunkComponentStore = chunkStore.store
                val sectionRef = chunkStore.getChunkSectionReferenceAtBlock(targetBlock.x, targetBlock.y, targetBlock.z)
                    ?: return true
                if (!sectionRef.isValid) return true

                val blockSection = chunkComponentStore.getComponent(sectionRef, BlockSection.getComponentType())
                    ?: return true
                val blockType = BlockType.getAssetMap().getAsset(blockSection.get(targetBlock.x, targetBlock.y, targetBlock.z))
                    ?: return true
                if (blockType == BlockType.EMPTY || blockType == BlockType.UNKNOWN) return true

                if (!world.gameplayConfig.worldConfig.isBlockBreakingAllowed(blockType)) return true

                val heldStack = if (autoEquipBestTool) {
                    DummyNpcWorldHelper.equipBestToolForBlock(ref, store, blockType)
                } else {
                    InventoryComponent.getItemInHand(store, ref)
                }
                val safeDamageStack = if (heldStack?.item?.weapon != null || heldStack?.item?.builderTool != null) {
                    null
                } else {
                    heldStack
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
                        null,
                        false,
                        damageScale,
                        SetBlockSettings.NONE,
                        false,
                        sectionRef,
                        store,
                        chunkComponentStore
                    )
                }
                session.breakCooldown = hitInterval
            }

            else -> Unit
        }
        return true
    }
}
