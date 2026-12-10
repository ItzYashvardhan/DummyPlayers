package me.justlime.dummyplayer.npc.action

import com.google.gson.JsonElement
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport
import com.hypixel.hytale.server.npc.asset.builder.Feature
import com.hypixel.hytale.server.npc.asset.builder.InstructionType
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder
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

class BuilderActionLootChestBlocks : BuilderActionBase() {
    private val range = DoubleHolder()
    private val openDelay = DoubleHolder()

    override fun getShortDescription(): String =
        "Opens a nearby chest, pauses briefly, loots placeable blocks, and closes the chest"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): Action = ActionLootChestBlocks(this, builderSupport)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): BuilderActionLootChestBlocks {
        getDouble(
            data,
            "Range",
            range,
            3.5,
            DoubleSingleValidator.greater0(),
            BuilderDescriptorState.Stable,
            "Maximum reach distance to loot the chest",
            null
        )
        getDouble(
            data,
            "OpenDelay",
            openDelay,
            0.55,
            DoubleSingleValidator.greater0(),
            BuilderDescriptorState.Stable,
            "Seconds to keep the chest open before taking blocks and moving on",
            null
        )
        requireFeature(EnumSet.of(Feature.Position))
        requireInstructionType(InstructionType.NPCOnlyInstructions)
        return this
    }

    fun getRange(support: BuilderSupport): Double = range.get(support.executionContext)

    fun getOpenDelay(support: BuilderSupport): Double = openDelay.get(support.executionContext)
}

class ActionLootChestBlocks(
    builder: BuilderActionLootChestBlocks,
    support: BuilderSupport
) : ActionBase(builder) {
    private val range = builder.getRange(support)
    private val openDelay = builder.getOpenDelay(support)
    private val targetVec = Vector3d()

    private var openChestPos: Vector3i? = null
    private var openChestRef: Ref<EntityStore>? = null
    private var waitRemaining = 0.0

    override fun canExecute(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        sensorInfo: InfoProvider?,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        if (!super.canExecute(ref, executionSupport, sensorInfo, dt, store)) return false
        val posProvider = sensorInfo?.positionProvider ?: return false
        if (!sensorInfo.hasPosition() || !posProvider.providePosition(targetVec)) return false

        val transform = store.getComponent(ref, TransformComponent.getComponentType()) ?: return false
        val inRange = transform.position.distanceSquared(targetVec) <= range * range
        if (!inRange && openChestPos != null) {
            closeTrackedChest(store)
        }
        return inRange
    }

    override fun execute(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        sensorInfo: InfoProvider?,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        super.execute(ref, executionSupport, sensorInfo, dt, store)

        val transform = store.getComponent(ref, TransformComponent.getComponentType()) ?: return true
        val combinedInv = DummyNpcWorldHelper.getCombinedInventory(ref, store) ?: return true
        val world = store.externalData.world

        val chest = DummyNpcWorldHelper.findClosestLootableChest(
            world = world,
            origin = transform.position,
            range = range,
            yRange = 4.0,
            preferReachableOnLandmass = false
        )
        if (chest == null) {
            closeTrackedChest(store)
            return true
        }

        val currentOpen = openChestPos
        if (currentOpen == null || currentOpen != chest.blockPos) {
            if (currentOpen != null) {
                closeTrackedChest(store)
            }
            openChestPos = Vector3i(chest.blockPos)
            openChestRef = ref
            waitRemaining = openDelay
            DummyNpcWorldHelper.setChestInteractionState(ref, world, chest.blockPos, open = true, accessor = store)
            return true
        }

        waitRemaining -= dt
        if (waitRemaining > 0.0) {
            return true
        }

        val container = chest.containerBlock.itemContainer
        var lootedAny = false
        var currentBlocks = DummyNpcWorldHelper.countPlaceableSolidBlocks(ref, store)
        val reserveCap = 32
        for (slot in 0 until container.capacity) {
            if (currentBlocks >= reserveCap) break
            val s = slot.toShort()
            val stack = container.getItemStack(s)
            if (DummyNpcWorldHelper.isPlaceableSolidBlockItem(stack) == null) continue

            val tx = container.moveItemStackFromSlot(s, combinedInv, false, true)
            if (tx.succeeded()) {
                lootedAny = true
                currentBlocks = DummyNpcWorldHelper.countPlaceableSolidBlocks(ref, store)
            }
        }

        if (lootedAny) {
            chest.stateInfo.markNeedsSaving()
            DummyNpcWorldHelper.equipAnyPlaceableHotbarSlot(ref, store)
        }

        closeTrackedChest(store)
        return true
    }

    override fun deactivate(executionSupport: ExecutionSupport, infoProvider: InfoProvider?) {
        super.deactivate(executionSupport, infoProvider)
        val ref = openChestRef ?: return
        if (!ref.isValid) {
            openChestPos = null
            openChestRef = null
            waitRemaining = 0.0
            return
        }
        closeTrackedChest(ref.store)
    }

    private fun closeTrackedChest(store: Store<EntityStore>) {
        val pos = openChestPos ?: return
        val ref = openChestRef
        if (ref != null && ref.isValid) {
            DummyNpcWorldHelper.setChestInteractionState(ref, store.externalData.world, pos, open = false, accessor = store)
        }
        openChestPos = null
        openChestRef = null
        waitRemaining = 0.0
    }
}
