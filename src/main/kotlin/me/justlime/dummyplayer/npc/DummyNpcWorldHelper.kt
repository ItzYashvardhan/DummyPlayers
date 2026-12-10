package me.justlime.dummyplayer.npc

import com.hypixel.hytale.assetstore.map.AssetMapWithIndexes
import com.hypixel.hytale.component.ComponentAccessor
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.component.spatial.SpatialResource
import com.hypixel.hytale.math.util.ChunkUtil
import com.hypixel.hytale.math.util.MathUtil
import com.hypixel.hytale.protocol.AnimationSlot
import com.hypixel.hytale.protocol.BlockMaterial
import com.hypixel.hytale.protocol.BlockRotation
import com.hypixel.hytale.protocol.Rotation
import com.hypixel.hytale.protocol.VelocityThresholdStyle
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType
import com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple
import com.hypixel.hytale.server.core.asset.type.itemanimation.config.ItemPlayerAnimations
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent
import com.hypixel.hytale.server.core.entity.AnimationUtils
import com.hypixel.hytale.server.core.entity.UUIDComponent
import com.hypixel.hytale.server.core.entity.entities.Player
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent
import com.hypixel.hytale.server.core.inventory.InventoryComponent
import com.hypixel.hytale.server.core.inventory.ItemStack
import com.hypixel.hytale.server.core.inventory.container.ItemContainer
import com.hypixel.hytale.server.core.modules.block.BlockModule
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent
import com.hypixel.hytale.server.core.modules.interaction.BlockPlaceUtils
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.server.OpenContainerInteraction
import com.hypixel.hytale.server.core.modules.splitvelocity.VelocityConfig
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings
import com.hypixel.hytale.server.core.universe.world.SoundUtil
import com.hypixel.hytale.server.core.universe.world.World
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.core.util.FillerBlockUtil
import com.hypixel.hytale.server.npc.components.NPCComponent
import com.hypixel.hytale.server.npc.util.EntityDetectionUtil
import org.joml.Vector3d
import org.joml.Vector3i
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sign

/**
 * Shared world, container, inventory, and 1xN island-bridging utilities for custom dummy NPCs.
 */
object DummyNpcWorldHelper {

    data class BlockEntry(val blockId: Int, val blockType: BlockType, val itemId: String)

    data class ChestMatch(
        val blockRef: Ref<ChunkStore>,
        val containerBlock: ItemContainerBlock,
        val stateInfo: BlockModule.BlockStateInfo,
        val blockPos: Vector3i,
        val centerPos: Vector3d
    )

    data class ConnectedLandmass(
        val seedX: Int,
        val seedGroundY: Int,
        val seedZ: Int,
        val columns: Set<Long>
    )

    class BridgeSession(
        val targetPos: Vector3d,
        val path: List<Vector3i>,
        var stepIndex: Int = 0,
        var sneakBridging: Boolean = false,
        var anchorCell: Vector3i? = null
    ) {
        fun currentCell(): Vector3i? = path.getOrNull(stepIndex)
    }

    class IslandMemory(
        val visitedAnchors: MutableList<Vector3d> = ArrayList(),
        var lockedTarget: Vector3d? = null,
        var scanCooldown: Double = 0.0
    )

    private const val MAX_LANDMASS_BFS_NODES = 4096
    const val PLAYER_HITBOX_HALF_WIDTH = 0.325
    const val SNEAK_EDGE_OVERLAP_MARGIN = 0.38
    private val activeBridges = ConcurrentHashMap<UUID, BridgeSession>()
    private val islandMemories = ConcurrentHashMap<UUID, IslandMemory>()
    private var animCycleCounter = 0

    fun getIslandMemory(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>): IslandMemory? {
        val uuid = accessor.getComponent(ref, UUIDComponent.getComponentType())?.uuid ?: return null
        return islandMemories.computeIfAbsent(uuid) { IslandMemory() }
    }

    fun getBridgeSession(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>): BridgeSession? {
        val uuid = accessor.getComponent(ref, UUIDComponent.getComponentType())?.uuid ?: return null
        return activeBridges[uuid]
    }

    fun setBridgeSession(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>, session: BridgeSession) {
        val uuid = accessor.getComponent(ref, UUIDComponent.getComponentType())?.uuid ?: return
        activeBridges[uuid] = session
    }

    fun clearBridgeSession(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>) {
        val uuid = accessor.getComponent(ref, UUIDComponent.getComponentType())?.uuid ?: return
        activeBridges.remove(uuid)
        setCrouching(ref, accessor, false)
    }

    fun setCrouching(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>, crouching: Boolean) {
        val movementStates = accessor.getComponent(ref, MovementStatesComponent.getComponentType()) ?: return
        movementStates.movementStates.crouching = crouching
    }

    fun isPlaceableSolidBlockItem(stack: ItemStack?): BlockEntry? {
        if (stack == null || ItemStack.isEmpty(stack)) return null
        val item = stack.item
        if (!item.hasBlockType()) return null
        val blockKey = item.blockId ?: return null
        val assetMap = BlockType.getAssetMap()
        val blockId = assetMap.getIndex(blockKey)
        if (blockId == AssetMapWithIndexes.NOT_FOUND) return null
        val blockType = assetMap.getAsset(blockId) ?: return null
        if (blockType == BlockType.EMPTY || blockType == BlockType.UNKNOWN) return null
        if (blockType.material != BlockMaterial.Solid) return null
        return BlockEntry(blockId, blockType, item.id)
    }

    fun getCombinedInventory(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>): ItemContainer? {
        return InventoryComponent.getCombined(accessor, ref, *InventoryComponent.HOTBAR_FIRST)
    }

    fun countPlaceableSolidBlocks(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>): Int {
        val combined = getCombinedInventory(ref, accessor) ?: return 0
        var total = 0
        for (slot in 0 until combined.capacity) {
            val stack = combined.getItemStack(slot.toShort()) ?: continue
            if (isPlaceableSolidBlockItem(stack) != null) {
                total += stack.quantity
            }
        }
        return total
    }

    fun hasPlaceableSolidBlock(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>): Boolean {
        return countPlaceableSolidBlocks(ref, accessor) > 0
    }

    data class HeldBlockSelection(
        val hotbarContainer: ItemContainer,
        val activeSlot: Byte,
        val itemStack: ItemStack
    )

    fun ensurePlaceableBlockInHotbar(ref: Ref<EntityStore>, store: Store<EntityStore>): HeldBlockSelection? {
        val hotbar = store.getComponent(ref, InventoryComponent.Hotbar.getComponentType()) ?: return null
        val hotbarInv = hotbar.inventory
        val currentActive = hotbar.activeSlot
        if (currentActive in 0 until hotbarInv.capacity) {
            val activeStack = hotbarInv.getItemStack(currentActive.toShort())
            if (activeStack != null && isPlaceableSolidBlockItem(activeStack) != null) {
                return HeldBlockSelection(hotbarInv, currentActive, activeStack)
            }
        }

        for (slot in 0 until hotbarInv.capacity) {
            val stack = hotbarInv.getItemStack(slot.toShort()) ?: continue
            if (isPlaceableSolidBlockItem(stack) != null) {
                val byteSlot = slot.toByte()
                hotbar.setActiveSlot(byteSlot, ref, store)
                return HeldBlockSelection(hotbarInv, byteSlot, stack)
            }
        }

        // Pull from storage/utility into a free hotbar slot so BlockPlaceUtils operates on Hotbar cleanly
        val storage = store.getComponent(ref, InventoryComponent.Storage.getComponentType())?.inventory
        if (storage != null) {
            var freeHotbarSlot: Short = -1
            for (slot in 0 until hotbarInv.capacity) {
                if (ItemStack.isEmpty(hotbarInv.getItemStack(slot.toShort()))) {
                    freeHotbarSlot = slot.toShort()
                    break
                }
            }
            if (freeHotbarSlot >= 0) {
                for (slot in 0 until storage.capacity) {
                    val stack = storage.getItemStack(slot.toShort()) ?: continue
                    if (isPlaceableSolidBlockItem(stack) == null) continue
                    val tx = storage.moveItemStackFromSlotToSlot(slot.toShort(), stack.quantity, hotbarInv, freeHotbarSlot)
                    if (tx.succeeded()) {
                        val byteSlot = freeHotbarSlot.toByte()
                        hotbar.setActiveSlot(byteSlot, ref, store)
                        val moved = hotbarInv.getItemStack(freeHotbarSlot) ?: continue
                        return HeldBlockSelection(hotbarInv, byteSlot, moved)
                    }
                }
            }
        }
        return null
    }

    fun equipBestToolForBlock(ref: Ref<EntityStore>, store: Store<EntityStore>, blockType: BlockType?): ItemStack? {
        val hotbar = store.getComponent(ref, InventoryComponent.Hotbar.getComponentType()) ?: return null
        val hotbarInv = hotbar.inventory
        val gathering = blockType?.gathering
        val primaryGatherType = gathering?.breaking?.gatherType
        val requiredQuality = gathering?.breaking?.quality ?: 0
        val toolDataKeys = gathering?.toolData?.keys ?: emptySet()

        var bestSlot = -1
        var bestScore = -1f
        var emptySlot = -1
        var nonWeaponSlot = -1

        fun scoreTool(stack: ItemStack?): Float {
            if (stack == null || ItemStack.isEmpty(stack)) return -1f
            val item = stack.item
            if (item.weapon != null || item.builderTool != null) return -1f
            val tool = item.tool ?: return -1f
            val specs = tool.specs ?: return -1f
            var top = -1f
            for (spec in specs) {
                if (spec.isIncorrect) continue
                val gt = spec.gatherType ?: continue
                val matches = (primaryGatherType != null && primaryGatherType == gt) || toolDataKeys.contains(gt)
                if (matches && spec.quality >= requiredQuality && spec.power > top) {
                    top = spec.power
                }
            }
            return top
        }

        for (slot in 0 until hotbarInv.capacity) {
            val stack = hotbarInv.getItemStack(slot.toShort())
            if (ItemStack.isEmpty(stack)) {
                if (emptySlot < 0) emptySlot = slot
                continue
            }
            if (stack != null && stack.item.weapon == null && stack.item.builderTool == null && nonWeaponSlot < 0) {
                nonWeaponSlot = slot
            }
            val score = scoreTool(stack)
            if (score > bestScore) {
                bestScore = score
                bestSlot = slot
            }
        }

        // Check Storage for a matching tool if none in hotbar
        if (bestScore <= 0f) {
            val storage = store.getComponent(ref, InventoryComponent.Storage.getComponentType())?.inventory
            val targetHotbarSlot = if (emptySlot >= 0) emptySlot else nonWeaponSlot
            if (storage != null && targetHotbarSlot >= 0) {
                var bestStorageSlot = -1
                var bestStorageScore = -1f
                for (slot in 0 until storage.capacity) {
                    val score = scoreTool(storage.getItemStack(slot.toShort()))
                    if (score > bestStorageScore) {
                        bestStorageScore = score
                        bestStorageSlot = slot
                    }
                }
                if (bestStorageSlot >= 0 && bestStorageScore > 0f) {
                    val stStack = storage.getItemStack(bestStorageSlot.toShort())
                    if (stStack != null && !ItemStack.isEmpty(stStack)) {
                        val tx = storage.moveItemStackFromSlotToSlot(
                            bestStorageSlot.toShort(),
                            stStack.quantity,
                            hotbarInv,
                            targetHotbarSlot.toShort()
                        )
                        if (tx.succeeded()) {
                            bestSlot = targetHotbarSlot
                            bestScore = bestStorageScore
                        }
                    }
                }
            }
        }

        if (bestScore > 0f && bestSlot >= 0) {
            val byteSlot = bestSlot.toByte()
            if (hotbar.activeSlot != byteSlot) {
                hotbar.setActiveSlot(byteSlot, ref, store)
            }
        } else {
            // Do NOT keep a Sword/Weapon in hand while mining (BlockHarvestUtils blocks weapon breaking!)
            val active = hotbar.activeSlot
            val activeStack = if (active in 0 until hotbarInv.capacity) hotbarInv.getItemStack(active.toShort()) else null
            if (activeStack != null && (activeStack.item.weapon != null || activeStack.item.builderTool != null)) {
                val fallback = if (emptySlot >= 0) emptySlot else nonWeaponSlot
                if (fallback >= 0 && hotbar.activeSlot != fallback.toByte()) {
                    hotbar.setActiveSlot(fallback.toByte(), ref, store)
                }
            }
        }

        val active = hotbar.activeSlot
        val result = if (active in 0 until hotbarInv.capacity) hotbarInv.getItemStack(active.toShort()) else null
        return if (result != null && (result.item.weapon != null || result.item.builderTool != null)) null else result
    }

    fun computePlacementNormal(ref: Ref<EntityStore>, store: Store<EntityStore>, targetPos: Vector3i): Vector3i {
        val transform = store.getComponent(ref, TransformComponent.getComponentType())
            ?: return Vector3i(0, 1, 0)
        val dx = transform.position.x - (targetPos.x + 0.5)
        val dy = transform.position.y - (targetPos.y + 0.5)
        val dz = transform.position.z - (targetPos.z + 0.5)
        return when {
            abs(dy) >= abs(dx) && abs(dy) >= abs(dz) -> Vector3i(0, if (dy >= 0) 1 else -1, 0)
            abs(dx) >= abs(dz) -> Vector3i(if (dx >= 0) 1 else -1, 0, 0)
            else -> Vector3i(0, 0, if (dz >= 0) 1 else -1)
        }
    }

    /**
     * Places a block using the full player pipeline ([BlockPlaceUtils.placeBlock]), firing
     * PlaceBlockEvent, validating world/environment permissions, consuming/refunding inventory items,
     * and updating connected neighbor blocks.
     */
    fun placeBlockLikePlayer(
        ref: Ref<EntityStore>,
        store: Store<EntityStore>,
        x: Int,
        y: Int,
        z: Int,
        overrideBlockTypeKey: String? = null,
        removeItem: Boolean = true,
        quickReplace: Boolean = false,
        quickRetype: Boolean = false,
        noPhysics: Boolean = false
    ): Boolean {
        val world = store.externalData.world
        val chunkStore = world.chunkStore
        val sectionRef = chunkStore.getChunkSectionReferenceAtBlock(x, y, z) ?: return false
        if (!sectionRef.isValid) return false

        val hotbar = store.getComponent(ref, InventoryComponent.Hotbar.getComponentType()) ?: return false
        val selection = if (overrideBlockTypeKey == null || removeItem) {
            ensurePlaceableBlockInHotbar(ref, store) ?: return false
        } else {
            val slot = if (hotbar.activeSlot in 0 until hotbar.inventory.capacity) hotbar.activeSlot else 0.toByte()
            HeldBlockSelection(hotbar.inventory, slot, hotbar.inventory.getItemStack(slot.toShort()) ?: ItemStack.EMPTY)
        }

        val targetPos = Vector3i(x, y, z)
        val normal = computePlacementNormal(ref, store, targetPos)
        val rotation = BlockRotation(Rotation.None, Rotation.None, Rotation.None)
        val heldStack: ItemStack? = if (ItemStack.isEmpty(selection.itemStack)) null else selection.itemStack

        return BlockPlaceUtils.placeBlock(
            ref,
            heldStack,
            overrideBlockTypeKey,
            selection.hotbarContainer,
            normal,
            targetPos,
            rotation,
            selection.activeSlot,
            removeItem,
            sectionRef,
            chunkStore.store,
            store,
            quickReplace,
            quickRetype,
            noPhysics
        )
    }

    fun consumeOnePlaceableBlock(ref: Ref<EntityStore>, store: Store<EntityStore>): BlockEntry? {
        val hotbar = store.getComponent(ref, InventoryComponent.Hotbar.getComponentType())
        if (hotbar != null) {
            val activeSlot = hotbar.activeSlot
            if (activeSlot in 0 until hotbar.inventory.capacity) {
                val activeStack = hotbar.inventory.getItemStack(activeSlot.toShort())
                val entry = isPlaceableSolidBlockItem(activeStack)
                if (entry != null) {
                    val tx = hotbar.inventory.removeItemStackFromSlot(activeSlot.toShort(), 1)
                    if (tx.succeeded()) return entry
                }
            }
        }

        val combined = getCombinedInventory(ref, store) ?: return null
        for (slot in 0 until combined.capacity) {
            val s = slot.toShort()
            val stack = combined.getItemStack(s)
            val entry = isPlaceableSolidBlockItem(stack) ?: continue
            val tx = combined.removeItemStackFromSlot(s, 1)
            if (tx.succeeded()) {
                equipAnyPlaceableHotbarSlot(ref, store)
                return entry
            }
        }
        return null
    }

    fun equipAnyPlaceableHotbarSlot(ref: Ref<EntityStore>, store: Store<EntityStore>) {
        val hotbar = store.getComponent(ref, InventoryComponent.Hotbar.getComponentType()) ?: return
        val inv = hotbar.inventory
        for (slot in 0 until inv.capacity) {
            if (isPlaceableSolidBlockItem(inv.getItemStack(slot.toShort())) != null) {
                val byteSlot = slot.toByte()
                if (hotbar.activeSlot != byteSlot) {
                    hotbar.setActiveSlot(byteSlot, ref, store)
                }
                return
            }
        }
    }

    fun containerHasPlaceableBlock(container: ItemContainer): Boolean {
        for (slot in 0 until container.capacity) {
            if (isPlaceableSolidBlockItem(container.getItemStack(slot.toShort())) != null) {
                return true
            }
        }
        return false
    }

    fun setChestInteractionState(
        ref: Ref<EntityStore>,
        world: World,
        pos: Vector3i,
        open: Boolean,
        accessor: ComponentAccessor<EntityStore>
    ) {
        val chunkStore = world.chunkStore
        val sectionRef = chunkStore.getChunkSectionReferenceAtBlock(pos.x, pos.y, pos.z) ?: return
        if (!sectionRef.isValid) return
        val section = chunkStore.store.getComponent(sectionRef, BlockSection.getComponentType()) ?: return
        val blockType = BlockType.getAssetMap().getAsset(section.get(pos.x, pos.y, pos.z)) ?: return

        val stateName = if (open) OpenContainerInteraction.OPEN_WINDOW else OpenContainerInteraction.CLOSE_WINDOW
        BlockOperations.setBlockInteractionState(chunkStore, sectionRef, pos.x, pos.y, pos.z, blockType, stateName, false)

        val interactionState = blockType.getBlockForState(stateName) ?: return
        val soundEventIndex = interactionState.interactionSoundEventIndex
        if (soundEventIndex == SoundEvent.EMPTY_ID) return

        val rotationIndex = section.getRotationIndex(pos.x, pos.y, pos.z)
        val soundPos = Vector3d()
        blockType.getBlockCenter(rotationIndex, soundPos)
        soundPos.add(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble())
        SoundUtil.playSoundEvent3d(ref, soundEventIndex, soundPos, accessor)
    }

    fun findClosestLootableChest(
        world: World,
        origin: Vector3d,
        range: Double,
        yRange: Double,
        preferReachableOnLandmass: Boolean = true
    ): ChestMatch? {
        val chunkStore = world.chunkStore
        val chunkComponentStore = chunkStore.store
        val spatialResource = chunkComponentStore.getResource(BlockModule.get().itemContainerSpatialResourceType)
        val candidates = SpatialResource.getThreadLocalReferenceList<ChunkStore>()
        spatialResource.spatialStructure.ordered(origin, range, candidates)

        val connected = if (preferReachableOnLandmass) {
            computeConnectedLandmass(world, origin, range).columns
        } else {
            emptySet()
        }

        var fallbackMatch: ChestMatch? = null

        for (blockRef in candidates) {
            if (!blockRef.isValid) continue
            val stateInfo = chunkComponentStore.getComponent(blockRef, BlockModule.BlockStateInfo.getComponentType())
                ?: continue
            val containerBlock = chunkComponentStore.getComponent(blockRef, ItemContainerBlock.getComponentType())
                ?: continue
            val sectionRef = stateInfo.sectionRef
            if (!sectionRef.isValid) continue
            val chunkSection = chunkComponentStore.getComponent(sectionRef, ChunkSection.getComponentType())
                ?: continue

            val idx = stateInfo.index
            val bx = ChunkUtil.worldCoordFromLocalCoord(chunkSection.x, ChunkUtil.xFromIndex(idx))
            val by = ChunkUtil.worldCoordFromLocalCoord(chunkSection.y, ChunkUtil.yFromIndex(idx))
            val bz = ChunkUtil.worldCoordFromLocalCoord(chunkSection.z, ChunkUtil.zFromIndex(idx))

            if (abs((by + 0.5) - origin.y) > yRange) continue
            if (!containerHasPlaceableBlock(containerBlock.itemContainer)) continue

            val match = ChestMatch(
                blockRef = blockRef,
                containerBlock = containerBlock,
                stateInfo = stateInfo,
                blockPos = Vector3i(bx, by, bz),
                centerPos = Vector3d(bx + 0.5, by.toDouble(), bz + 0.5)
            )

            if (!preferReachableOnLandmass || connected.isEmpty() || isNearConnectedLandmass(connected, bx, bz)) {
                return match
            }

            if (fallbackMatch == null) {
                fallbackMatch = match
            }
        }
        return if (preferReachableOnLandmass) null else fallbackMatch
    }

    private fun isNearConnectedLandmass(connected: Set<Long>, bx: Int, bz: Int): Boolean {
        for (dx in -2..2) {
            for (dz in -2..2) {
                if (connected.contains(packColumn(bx + dx, bz + dz))) return true
            }
        }
        return false
    }

    fun getBlockTypeAt(chunkStore: ChunkStore, x: Int, y: Int, z: Int): BlockType? {
        val sectionRef = chunkStore.getChunkSectionReferenceAtBlock(x, y, z)
        if (sectionRef == null || !sectionRef.isValid) return BlockType.EMPTY
        val blockSection = chunkStore.store.getComponent(sectionRef, BlockSection.getComponentType())
            ?: return BlockType.EMPTY
        return BlockType.getAssetMap().getAsset(blockSection.get(x, y, z))
    }

    fun isSolidAt(chunkStore: ChunkStore, x: Int, y: Int, z: Int): Boolean {
        val blockType = getBlockTypeAt(chunkStore, x, y, z) ?: return false
        return blockType != BlockType.EMPTY &&
            blockType != BlockType.UNKNOWN &&
            blockType.material == BlockMaterial.Solid
    }

    fun isPassableAt(chunkStore: ChunkStore, x: Int, y: Int, z: Int): Boolean {
        val blockType = getBlockTypeAt(chunkStore, x, y, z) ?: return true
        return blockType == BlockType.EMPTY || blockType.material != BlockMaterial.Solid
    }

    fun isStandable(chunkStore: ChunkStore, x: Int, groundY: Int, z: Int): Boolean {
        return isSolidAt(chunkStore, x, groundY, z) &&
            isPassableAt(chunkStore, x, groundY + 1, z) &&
            isPassableAt(chunkStore, x, groundY + 2, z)
    }

    fun findStandableNear(chunkStore: ChunkStore, x: Int, z: Int, refY: Int, minDy: Int, maxDy: Int): Int? {
        var offset = 0
        val maxSpan = max(abs(minDy), abs(maxDy))
        while (offset <= maxSpan) {
            if (offset == 0) {
                if (0 in minDy..maxDy && isStandable(chunkStore, x, refY, z)) return refY
            } else {
                if (offset <= maxDy && isStandable(chunkStore, x, refY + offset, z)) return refY + offset
                if (-offset >= minDy && isStandable(chunkStore, x, refY - offset, z)) return refY - offset
            }
            offset++
        }
        return null
    }

    fun hasSolidSupportInColumn(chunkStore: ChunkStore, x: Int, z: Int, minY: Int, maxY: Int): Boolean {
        for (y in maxY downTo minY) {
            if (isSolidAt(chunkStore, x, y, z)) return true
        }
        return false
    }

    fun placeBlockAt(chunkStore: ChunkStore, x: Int, y: Int, z: Int, entry: BlockEntry): Boolean {
        val sectionRef = chunkStore.getChunkSectionReferenceAtBlock(x, y, z) ?: return false
        return sectionRef.isValid && BlockOperations.setBlock(
            chunkStore,
            sectionRef,
            x,
            y,
            z,
            entry.blockId,
            entry.blockType,
            RotationTuple.NONE_INDEX,
            FillerBlockUtil.NO_FILLER,
            SetBlockSettings.NONE
        )
    }

    fun packColumn(x: Int, z: Int): Long {
        return (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)
    }

    fun computeConnectedLandmass(world: World, origin: Vector3d, range: Double): ConnectedLandmass {
        val chunkStore = world.chunkStore
        val startX = MathUtil.floor(origin.x)
        val footY = MathUtil.floor(origin.y + 0.05)
        val startZ = MathUtil.floor(origin.z)

        var startGroundY = findStandableNear(chunkStore, startX, startZ, footY - 1, -2, 1)
        var bfsSeedX = startX
        var bfsSeedZ = startZ
        if (startGroundY == null) {
            outer@ for (dx in -1..1) {
                for (dz in -1..1) {
                    val found = findStandableNear(chunkStore, startX + dx, startZ + dz, footY - 1, -2, 1)
                    if (found != null) {
                        startGroundY = found
                        bfsSeedX = startX + dx
                        bfsSeedZ = startZ + dz
                        break@outer
                    }
                }
            }
        }
        val baseY = startGroundY ?: (footY - 1)
        val maxRadius = max(4, MathUtil.ceil(range) + 8)

        val connected = HashSet<Long>(512)
        val queue = ArrayDeque<Long>(512)
        val yQueue = ArrayDeque<Int>(512)

        val seedKey = packColumn(bfsSeedX, bfsSeedZ)
        connected.add(seedKey)
        queue.add(seedKey)
        yQueue.add(baseY)

        val neighborOffsets = intArrayOf(1, 0, -1, 0, 0, 1, 0, -1)
        while (queue.isNotEmpty() && connected.size < MAX_LANDMASS_BFS_NODES) {
            val packed = queue.removeFirst()
            val curY = yQueue.removeFirst()
            val cx = (packed shr 32).toInt()
            val cz = packed.toInt()

            var i = 0
            while (i < neighborOffsets.size) {
                val nx = cx + neighborOffsets[i]
                val nz = cz + neighborOffsets[i + 1]
                i += 2

                if (abs(nx - startX) > maxRadius || abs(nz - startZ) > maxRadius) continue
                val nKey = packColumn(nx, nz)
                if (connected.contains(nKey)) continue

                val ny = findStandableNear(chunkStore, nx, nz, curY, -2, 1) ?: continue
                if (ny > curY && !isPassableAt(chunkStore, cx, curY + 3, cz)) continue
                connected.add(nKey)
                queue.add(nKey)
                yQueue.add(ny)
            }
        }

        return ConnectedLandmass(bfsSeedX, baseY, bfsSeedZ, connected)
    }

    /**
     * Scans outward from [landmass] to find the closest standable target block on a disconnected island,
     * avoiding areas around [visitedAnchors] unless no fresh island exists.
     */
    fun findDisconnectedIslandTarget(
        world: World,
        origin: Vector3d,
        range: Double,
        yRange: Double,
        visitedAnchors: List<Vector3d> = emptyList()
    ): Vector3d? {
        val chunkStore = world.chunkStore
        val landmass = computeConnectedLandmass(world, origin, range)
        val startX = landmass.seedX
        val baseY = landmass.seedGroundY
        val startZ = landmass.seedZ
        val connected = landmass.columns

        val maxRadius = max(2, MathUtil.ceil(range))
        val maxYDelta = max(2, MathUtil.ceil(yRange))
        val rangeSq = range * range

        var bestDistSq = Double.MAX_VALUE
        var bestTarget: Vector3d? = null

        for (r in 2..maxRadius) {
            if (r.toDouble() * r.toDouble() >= bestDistSq) break

            for (dx in -r..r) {
                for (dz in -r..r) {
                    if (abs(dx) != r && abs(dz) != r) continue

                    val distSqXZ = (dx * dx + dz * dz).toDouble()
                    if (distSqXZ > rangeSq || distSqXZ >= bestDistSq) continue

                    val tx = startX + dx
                    val tz = startZ + dz
                    if (connected.contains(packColumn(tx, tz))) continue

                    val ty = findStandableNear(chunkStore, tx, tz, baseY, -maxYDelta, maxYDelta) ?: continue
                    if (!hasVoidGapAlongCorridor(chunkStore, startX, baseY, startZ, tx, ty, tz)) continue

                    val candidate = Vector3d(tx + 0.5, ty + 1.0, tz + 0.5)
                    if (isNearAnyAnchor(candidate, visitedAnchors, 10.0)) continue

                    bestDistSq = distSqXZ
                    bestTarget = candidate
                }
            }
        }

        return bestTarget
    }

    private fun isNearAnyAnchor(candidate: Vector3d, anchors: List<Vector3d>, radius: Double): Boolean {
        val rSq = radius * radius
        for (anchor in anchors) {
            val dx = candidate.x - anchor.x
            val dz = candidate.z - anchor.z
            if (dx * dx + dz * dz <= rSq) return true
        }
        return false
    }

    private fun hasVoidGapAlongCorridor(
        chunkStore: ChunkStore,
        sx: Int,
        sy: Int,
        sz: Int,
        tx: Int,
        ty: Int,
        tz: Int
    ): Boolean {
        val ddx = (tx - sx).toDouble()
        val ddz = (tz - sz).toDouble()
        val len = kotlin.math.hypot(ddx, ddz)
        if (len < 1.5) return false

        val px = -ddz / len
        val pz = ddx / len

        // All 3 corridor lanes (center and +/-1 perpendicular) must cross void somewhere
        // so concave bays on the same island are not mistaken for a separate island.
        for (lane in -1..1) {
            val ox = round(px * lane).toInt()
            val oz = round(pz * lane).toInt()
            if (!hasVoidGapOnSingleRay(chunkStore, sx + ox, sy, sz + oz, tx + ox, ty, tz + oz)) {
                return false
            }
        }
        return true
    }

    private fun hasVoidGapOnSingleRay(
        chunkStore: ChunkStore,
        sx: Int,
        sy: Int,
        sz: Int,
        tx: Int,
        ty: Int,
        tz: Int
    ): Boolean {
        val steps = max(abs(tx - sx), abs(tz - sz))
        if (steps <= 1) return false

        val minCheckY = min(sy, ty) - 3
        val maxCheckY = max(sy, ty) + 2

        for (step in 1 until steps) {
            val t = step.toDouble() / steps.toDouble()
            val cx = MathUtil.floor(sx + 0.5 + (tx - sx) * t)
            val cz = MathUtil.floor(sz + 0.5 + (tz - sz) * t)
            if (!hasSolidSupportInColumn(chunkStore, cx, cz, minCheckY, maxCheckY)) {
                return true
            }
        }
        return false
    }

    /**
     * Builds a strictly 1-block-wide, 4-connected straight DDA grid path from the edge cell (startX, startZ)
     * to the target island cell (targetX, targetZ).
     */
    fun computeStraightBridgeLine(
        startX: Int,
        startGroundY: Int,
        startZ: Int,
        targetX: Int,
        targetGroundY: Int,
        targetZ: Int
    ): List<Vector3i> {
        val result = ArrayList<Vector3i>()
        val dx = abs(targetX - startX)
        val dz = abs(targetZ - startZ)
        val totalSteps = dx + dz
        if (totalSteps == 0) return result

        val stepX = (targetX - startX).sign
        val stepZ = (targetZ - startZ).sign

        var cx = startX
        var cz = startZ

        // 4-connected supercover / DDA stepping along the exact center line
        var tMaxX = if (dx > 0) 0.5 / dx else Double.POSITIVE_INFINITY
        var tMaxZ = if (dz > 0) 0.5 / dz else Double.POSITIVE_INFINITY
        val tDeltaX = if (dx > 0) 1.0 / dx else Double.POSITIVE_INFINITY
        val tDeltaZ = if (dz > 0) 1.0 / dz else Double.POSITIVE_INFINITY

        var step = 0
        while (cx != targetX || cz != targetZ) {
            if (tMaxX <= tMaxZ && cx != targetX) {
                cx += stepX
                tMaxX += tDeltaX
            } else if (cz != targetZ) {
                cz += stepZ
                tMaxZ += tDeltaZ
            } else {
                cx += stepX
                tMaxX += tDeltaX
            }
            step++

            val progress = step.toDouble() / totalSteps.toDouble()
            val y = startGroundY + round((targetGroundY - startGroundY) * progress).toInt()
            result.add(Vector3i(cx, y, cz))
        }
        return result
    }

    /**
     * Checks both NPC physics ground state AND immediate hitbox voxel overlap at the dummy's feet.
     * Prevents mid-air block spamming the moment the block underneath is broken.
     */
    fun isDummyOnSolidGround(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>): Boolean {
        val npcType = NPCComponent.getComponentType()
        val npc = if (npcType != null) accessor.getComponent(ref, npcType) else null
        val mc = npc?.role?.activeMotionController
        if (mc != null) {
            // Note: MotionControllerWalk sets MotionKind.DROPPING (movementStates.falling = true) while
            // external knockback/jump velocity is still decaying even after touching ground; trust mc.onGround().
            if (!mc.onGround()) return false
        } else {
            val movementStates = accessor.getComponent(ref, MovementStatesComponent.getComponentType())?.movementStates
            if (movementStates != null && movementStates.falling) return false
        }

        val transform = accessor.getComponent(ref, TransformComponent.getComponentType()) ?: return false
        val pos = transform.position
        val box = accessor.getComponent(ref, BoundingBox.getComponentType())?.boundingBox

        val minOffX = (box?.min?.x ?: -PLAYER_HITBOX_HALF_WIDTH) + 0.005
        val maxOffX = (box?.max?.x ?: PLAYER_HITBOX_HALF_WIDTH) - 0.005
        val minOffZ = (box?.min?.z ?: -PLAYER_HITBOX_HALF_WIDTH) + 0.005
        val maxOffZ = (box?.max?.z ?: PLAYER_HITBOX_HALF_WIDTH) - 0.005

        val bxMin = MathUtil.floor(pos.x + minOffX)
        val bxMax = MathUtil.floor(pos.x + maxOffX)
        val bzMin = MathUtil.floor(pos.z + minOffZ)
        val bzMax = MathUtil.floor(pos.z + maxOffZ)
        val supportY = MathUtil.floor(pos.y - 0.12)

        val chunkStore = accessor.getExternalData().world.chunkStore
        for (bx in bxMin..bxMax) {
            for (bz in bzMin..bzMax) {
                if (isSolidAt(chunkStore, bx, supportY, bz)) return true
            }
        }
        return false
    }

    /**
     * Computes the outer lip/corner coordinate on block (curX, curZ) where a crouching player stands
     * when sneak-bridging toward (nextX, nextZ), keeping player HitBox (±0.325) safely supported.
     */
    fun computeSneakEdgePoint(
        curX: Int,
        curZ: Int,
        nextX: Int,
        nextZ: Int,
        hitboxHalfWidth: Double = PLAYER_HITBOX_HALF_WIDTH
    ): Vector3d {
        // Keep entity center safely inside current block (<= 0.44 from block center) so MotionControllerWalk
        // doesn't trip MaxDropHeight ledge clamping while player hitbox (±0.325) hangs over the edge lip.
        val reach = (0.5 + hitboxHalfWidth - SNEAK_EDGE_OVERLAP_MARGIN).coerceIn(0.36, 0.45)
        val dx = (nextX - curX).sign.toDouble()
        val dz = (nextZ - curZ).sign.toDouble()
        val ex = curX + 0.5 + dx * reach
        val ez = curZ + 0.5 + dz * reach
        return Vector3d(ex, 0.0, ez)
    }

    fun playPlaceBlockAnimation(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>) {
        val heldAnimSet = InventoryComponent.getItemInHand(accessor, ref)?.item?.playerAnimationsId
        val animMap = ItemPlayerAnimations.getAssetMap()
        val setId = if (!heldAnimSet.isNullOrEmpty() && animMap.getAsset(heldAnimSet)?.animations?.containsKey("Build") == true) {
            heldAnimSet
        } else {
            "Block"
        }
        val anims = animMap.getAsset(setId)?.animations
        val animId = if ((animCycleCounter++ % 3 == 2) && anims?.containsKey("SwingDown") == true) {
            "SwingDown"
        } else {
            "Build"
        }
        AnimationUtils.playAnimation(ref, AnimationSlot.Action, setId, animId, false, accessor)
    }

    fun playDestroyBlockAnimation(
        ref: Ref<EntityStore>,
        accessor: ComponentAccessor<EntityStore>,
        heldItemStack: ItemStack? = null
    ) {
        val stack = heldItemStack ?: InventoryComponent.getItemInHand(accessor, ref)
        val heldAnimSet = stack?.item?.playerAnimationsId
        val animMap = ItemPlayerAnimations.getAssetMap()
        val cycle = animCycleCounter++

        if (!heldAnimSet.isNullOrEmpty()) {
            val anims = animMap.getAsset(heldAnimSet)?.animations
            if (anims != null) {
                // Match Hytale tool animations: Pickaxe("Mine"), Hatchet("Chop"), Shovel("Dig"), Block("SwingDown"/"SwingLeft"/"SwingRight")
                val toolPrimary = arrayOf("Mine", "Chop", "Dig")
                for (anim in toolPrimary) {
                    if (anims.containsKey(anim)) {
                        AnimationUtils.playAnimation(ref, AnimationSlot.Action, heldAnimSet, anim, false, accessor)
                        return
                    }
                }
                val swings = arrayOf("SwingDown", "SwingLeft", "SwingRight", "SwingUpLeft").filter { anims.containsKey(it) }
                if (swings.isNotEmpty()) {
                    val chosen = swings[cycle % swings.size]
                    AnimationUtils.playAnimation(ref, AnimationSlot.Action, heldAnimSet, chosen, false, accessor)
                    return
                }
            }
        }

        val defaultAnims = animMap.getAsset("Default")?.animations
        val fallbackSwings = arrayOf("SwingLeft", "SwingRight", "SwingUpLeft").filter { defaultAnims?.containsKey(it) == true }
        val chosenFallback = if (fallbackSwings.isNotEmpty()) fallbackSwings[cycle % fallbackSwings.size] else "SwingLeft"
        AnimationUtils.playAnimation(ref, AnimationSlot.Action, "Default", chosenFallback, false, accessor)
    }

    fun triggerHandMantleClimb(
        ref: Ref<EntityStore>,
        accessor: ComponentAccessor<EntityStore>,
        dirX: Double,
        dirZ: Double,
        horizontalSpeed: Double,
        upwardVy: Double,
        climbHeightBlocks: Int = 2
    ): Boolean {
        val npcType = NPCComponent.getComponentType() ?: return false
        val npc = accessor.getComponent(ref, npcType) ?: return false
        val mc = npc.role?.activeMotionController ?: return false
        if (!isDummyOnSolidGround(ref, accessor)) return false

        val movementStates = accessor.getComponent(ref, MovementStatesComponent.getComponentType())?.movementStates
        if (movementStates != null) {
            movementStates.crouching = false
            movementStates.jumping = climbHeightBlocks <= 2
            movementStates.climbing = climbHeightBlocks > 2
        }

        mc.setUseFixedKnockback(true)
        mc.clearExternalForces()

        val climbConfig = VelocityConfig().apply {
            groundResistance = 1.0f
            groundResistanceMax = 1.0f
            airResistance = 0.996f
            airResistanceMax = 0.996f
            threshold = 12f
            style = VelocityThresholdStyle.Linear
        }

        // Avoid MantleUp here: Mantle_Up.blockyanim offsets Pelvis by (-126 Y, -50 Z) assuming the entity
        // already snapped to the top ledge, which visually teleports the dummy back down to the start.
        val animName = if (climbHeightBlocks <= 2) "Jump" else "ClimbUp"
        AnimationUtils.playAnimation(ref, AnimationSlot.Movement, null, animName, false, accessor)
        mc.addVelocity(Vector3d(dirX * horizontalSpeed, upwardVy, dirZ * horizontalSpeed), climbConfig, 1.0f)
        return true
    }

    fun finishHandMantleClimb(
        ref: Ref<EntityStore>,
        accessor: ComponentAccessor<EntityStore>,
        dirX: Double,
        dirZ: Double
    ) {
        val movementStates = accessor.getComponent(ref, MovementStatesComponent.getComponentType())?.movementStates
        if (movementStates != null) {
            movementStates.climbing = false
            movementStates.jumping = false
        }
        AnimationUtils.playAnimation(ref, AnimationSlot.Movement, null, "Jump", false, accessor)

        val npcType = NPCComponent.getComponentType() ?: return
        val npc = accessor.getComponent(ref, npcType) ?: return
        val mc = npc.role?.activeMotionController ?: return
        val nudgeConfig = VelocityConfig().apply {
            groundResistance = 0.98f
            groundResistanceMax = 0.98f
            airResistance = 0.98f
            airResistanceMax = 0.98f
            threshold = 10f
            style = VelocityThresholdStyle.Linear
        }
        mc.setUseFixedKnockback(true)
        mc.clearExternalForces()
        mc.addVelocity(Vector3d(dirX * 4.2, 2.6, dirZ * 4.2), nudgeConfig, 1.0f)
    }

    fun clearClimbingState(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>) {
        val movementStates = accessor.getComponent(ref, MovementStatesComponent.getComponentType())?.movementStates ?: return
        movementStates.climbing = false
    }

    fun triggerPlayerJump(
        ref: Ref<EntityStore>,
        accessor: ComponentAccessor<EntityStore>,
        dirX: Double,
        dirZ: Double,
        horizontalSpeed: Double,
        jumpVy: Double = 11.8
    ): Boolean {
        val npcType = NPCComponent.getComponentType() ?: return false
        val npc = accessor.getComponent(ref, npcType) ?: return false
        val mc = npc.role?.activeMotionController ?: return false
        if (!isDummyOnSolidGround(ref, accessor)) return false

        val movementStates = accessor.getComponent(ref, MovementStatesComponent.getComponentType())?.movementStates
        if (movementStates != null) {
            movementStates.crouching = false
            movementStates.jumping = true
        }

        // Enable Hytale's fixed-knockback velocity pipeline with near-zero takeoff ground loss
        // so parkour gap impulses retain their vertical + horizontal arc cleanly in mid-air.
        mc.setUseFixedKnockback(true)
        mc.clearExternalForces()

        val jumpConfig = VelocityConfig().apply {
            groundResistance = 1.0f
            groundResistanceMax = 1.0f
            airResistance = 0.996f
            airResistanceMax = 0.996f
            threshold = 10f
            style = VelocityThresholdStyle.Linear
        }

        AnimationUtils.playAnimation(ref, AnimationSlot.Movement, null, "Jump", false, accessor)
        mc.addVelocity(Vector3d(dirX * horizontalSpeed, jumpVy, dirZ * horizontalSpeed), jumpConfig, 1.0f)
        return true
    }

    fun clearJumpHorizontalMomentum(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>) {
        val npcType = NPCComponent.getComponentType() ?: return
        val npc = accessor.getComponent(ref, npcType) ?: return
        npc.role?.activeMotionController?.clearExternalForces()
    }

    private fun weaponCombatScore(stack: ItemStack?): Int {
        if (stack == null || ItemStack.isEmpty(stack)) return -1
        val item = stack.item
        if (item.weapon == null) return -1
        var score = 1000 + item.itemLevel * 10
        if (item.id.contains("Sword", ignoreCase = true)) score += 300
        return score
    }

    fun equipBestWeaponForCombat(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>): ItemStack? {
        val hotbar = accessor.getComponent(ref, InventoryComponent.Hotbar.getComponentType()) ?: return null
        val hotbarInv = hotbar.inventory

        var bestSlot = -1
        var bestScore = -1
        var emptySlot = -1

        for (slot in 0 until hotbarInv.capacity) {
            val stack = hotbarInv.getItemStack(slot.toShort())
            if (ItemStack.isEmpty(stack)) {
                if (emptySlot < 0) emptySlot = slot
                continue
            }
            val score = weaponCombatScore(stack)
            if (score > bestScore) {
                bestScore = score
                bestSlot = slot
            }
        }

        if (bestSlot < 0) {
            // Pull best weapon from storage into an available hotbar slot if possible
            val storage = accessor.getComponent(ref, InventoryComponent.Storage.getComponentType())?.inventory
            if (storage != null && emptySlot >= 0) {
                var bestStorageSlot = -1
                var bestStorageScore = -1
                for (slot in 0 until storage.capacity) {
                    val score = weaponCombatScore(storage.getItemStack(slot.toShort()))
                    if (score > bestStorageScore) {
                        bestStorageScore = score
                        bestStorageSlot = slot
                    }
                }
                if (bestStorageSlot >= 0) {
                    val stack = storage.getItemStack(bestStorageSlot.toShort())
                    if (stack != null && !ItemStack.isEmpty(stack)) {
                        val tx = storage.moveItemStackFromSlotToSlot(
                            bestStorageSlot.toShort(),
                            stack.quantity,
                            hotbarInv,
                            emptySlot.toShort()
                        )
                        if (tx.succeeded()) {
                            bestSlot = emptySlot
                        }
                    }
                }
            }
        }

        if (bestSlot >= 0) {
            val byteSlot = bestSlot.toByte()
            if (hotbar.activeSlot != byteSlot) {
                hotbar.setActiveSlot(byteSlot, ref, accessor)
            }
            return hotbarInv.getItemStack(bestSlot.toShort())
        }

        // No weapon in inventory: avoid visibly holding a building block while punching
        val active = hotbar.activeSlot
        val activeStack = if (active in 0 until hotbarInv.capacity) hotbarInv.getItemStack(active.toShort()) else null
        if (emptySlot >= 0 && isPlaceableSolidBlockItem(activeStack) != null) {
            val byteEmpty = emptySlot.toByte()
            if (hotbar.activeSlot != byteEmpty) {
                hotbar.setActiveSlot(byteEmpty, ref, accessor)
            }
            return null
        }
        return activeStack
    }

    fun canInventoryBreakBlock(ref: Ref<EntityStore>?, accessor: ComponentAccessor<EntityStore>?, blockType: BlockType): Boolean {
        val breaking = blockType.gathering?.breaking ?: return blockType.gathering?.isSoft == true
        val reqQuality = breaking.quality
        if (reqQuality <= 0) return true
        if (ref == null || accessor == null) return false

        val combined = getCombinedInventory(ref, accessor) ?: return false
        val gatherType = breaking.gatherType
        val toolDataKeys = blockType.gathering?.toolData?.keys ?: emptySet()

        for (slot in 0 until combined.capacity) {
            val stack = combined.getItemStack(slot.toShort()) ?: continue
            if (ItemStack.isEmpty(stack)) continue
            val item = stack.item
            if (item.weapon != null || item.builderTool != null) continue
            val specs = item.tool?.specs ?: continue
            for (spec in specs) {
                if (spec.isIncorrect) continue
                val gt = spec.gatherType ?: continue
                if (((gatherType != null && gatherType == gt) || toolDataKeys.contains(gt)) && spec.quality >= reqQuality) {
                    return true
                }
            }
        }
        return false
    }

    fun isBreakableObstacle(
        world: World,
        chunkStore: ChunkStore,
        x: Int,
        y: Int,
        z: Int,
        breakerRef: Ref<EntityStore>? = null,
        accessor: ComponentAccessor<EntityStore>? = null
    ): Boolean {
        val blockType = getBlockTypeAt(chunkStore, x, y, z) ?: return false
        if (blockType == BlockType.EMPTY || blockType == BlockType.UNKNOWN) return false
        if (blockType.material != BlockMaterial.Solid) return false
        if (!world.gameplayConfig.worldConfig.isBlockBreakingAllowed(blockType)) return false
        if (blockType.gathering?.breaking == null) return false
        if (blockType.id.contains("Chest", ignoreCase = true) || blockType.id.contains("Container", ignoreCase = true)) {
            return false
        }
        if (breakerRef != null && accessor != null && !canInventoryBreakBlock(breakerRef, accessor, blockType)) {
            return false
        }
        return true
    }

    fun isValidHuntTarget(
        selfRef: Ref<EntityStore>,
        targetRef: Ref<EntityStore>,
        accessor: ComponentAccessor<EntityStore>,
        targetPlayers: Boolean,
        targetNPCs: Boolean
    ): Boolean {
        if (targetRef == selfRef || !targetRef.isValid) return false
        if (accessor.getArchetype(targetRef).contains(DeathComponent.getComponentType())) return false

        val playerComp = accessor.getComponent(targetRef, Player.getComponentType())
        if (playerComp != null) {
            return targetPlayers && EntityDetectionUtil.isDetectableByNPCs(targetRef, accessor, playerComp)
        }

        val npcType = NPCComponent.getComponentType() ?: return false
        accessor.getComponent(targetRef, npcType) ?: return false
        return targetNPCs && EntityDetectionUtil.isDetectableByNPCs(targetRef, accessor)
    }
}
