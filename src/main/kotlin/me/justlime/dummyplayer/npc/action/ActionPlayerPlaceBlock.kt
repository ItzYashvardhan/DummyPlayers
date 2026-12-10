package me.justlime.dummyplayer.npc.action

import com.google.gson.JsonElement
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.math.util.MathUtil
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType
import com.hypixel.hytale.server.core.asset.type.item.config.Item
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport
import com.hypixel.hytale.server.npc.asset.builder.Feature
import com.hypixel.hytale.server.npc.asset.builder.InstructionType
import com.hypixel.hytale.server.npc.asset.builder.holder.AssetHolder
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder
import com.hypixel.hytale.server.npc.asset.builder.holder.IntHolder
import com.hypixel.hytale.server.npc.asset.builder.validators.AssetValidator
import com.hypixel.hytale.server.npc.asset.builder.validators.DoubleSingleValidator
import com.hypixel.hytale.server.npc.asset.builder.validators.asset.ItemExistsValidator
import com.hypixel.hytale.server.npc.corecomponents.ActionBase
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderActionBase
import com.hypixel.hytale.server.npc.instructions.Action
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider
import me.justlime.dummyplayer.npc.DummyNpcWorldHelper
import org.joml.Vector3d
import java.util.EnumSet

class BuilderActionPlayerPlaceBlock : BuilderActionBase() {
    private val range = DoubleHolder()
    private val blockType = AssetHolder()
    private val removeItem = BooleanHolder()
    private val offsetY = IntHolder()
    private val quickReplace = BooleanHolder()
    private val quickRetype = BooleanHolder()
    private val noPhysics = BooleanHolder()
    private val cooldown = DoubleHolder()

    override fun getShortDescription(): String =
        "Places a block at the sensed target using the full player BlockPlaceUtils pipeline"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): Action = ActionPlayerPlaceBlock(this, builderSupport)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): BuilderActionPlayerPlaceBlock {
        getDouble(
            data,
            "Range",
            range,
            5.0,
            DoubleSingleValidator.greater0(),
            BuilderDescriptorState.Stable,
            "Maximum placement reach distance",
            null
        )
        getAsset(
            data,
            "BlockType",
            blockType,
            "",
            ItemExistsValidator.withConfig(AssetValidator.CanBeEmpty),
            BuilderDescriptorState.Stable,
            "Optional block item/type key override; when empty, uses the block held in inventory",
            null
        )
        getBoolean(
            data,
            "RemoveItem",
            removeItem,
            true,
            BuilderDescriptorState.Stable,
            "Whether placing consumes 1 block item from inventory in Adventure mode",
            null
        )
        getInt(
            data,
            "OffsetY",
            offsetY,
            0,
            null,
            BuilderDescriptorState.Stable,
            "Vertical block offset applied to the sensed position",
            null
        )
        getBoolean(
            data,
            "QuickReplace",
            quickReplace,
            false,
            BuilderDescriptorState.Stable,
            "Creative-only quick replace setting",
            null
        )
        getBoolean(
            data,
            "QuickRetype",
            quickRetype,
            false,
            BuilderDescriptorState.Stable,
            "Creative-only quick retype setting",
            null
        )
        getBoolean(
            data,
            "NoPhysics",
            noPhysics,
            false,
            BuilderDescriptorState.Stable,
            "Creative-only no-physics setting",
            null
        )
        getDouble(
            data,
            "Cooldown",
            cooldown,
            0.2,
            DoubleSingleValidator.greaterEqual0(),
            BuilderDescriptorState.Stable,
            "Minimum seconds between placements",
            null
        )
        requireFeature(EnumSet.of(Feature.Position))
        requireInstructionType(InstructionType.NPCOnlyInstructions)
        return this
    }

    fun getRange(support: BuilderSupport): Double = range.get(support.executionContext)
    fun getBlockType(support: BuilderSupport): String? = blockType.get(support.executionContext)?.takeIf {
        it.isNotEmpty() && it != BlockType.EMPTY_KEY && it != BlockType.UNKNOWN_KEY
    }?.let { key ->
        Item.getAssetMap().getAsset(key)?.blockId ?: key
    }
    fun isRemoveItem(support: BuilderSupport): Boolean = removeItem.get(support.executionContext)
    fun getOffsetY(support: BuilderSupport): Int = offsetY.get(support.executionContext)
    fun isQuickReplace(support: BuilderSupport): Boolean = quickReplace.get(support.executionContext)
    fun isQuickRetype(support: BuilderSupport): Boolean = quickRetype.get(support.executionContext)
    fun isNoPhysics(support: BuilderSupport): Boolean = noPhysics.get(support.executionContext)
    fun getCooldown(support: BuilderSupport): Double = cooldown.get(support.executionContext)
}

class ActionPlayerPlaceBlock(
    builder: BuilderActionPlayerPlaceBlock,
    support: BuilderSupport
) : ActionBase(builder) {
    private val range = builder.getRange(support)
    private val blockTypeOverride = builder.getBlockType(support)
    private val removeItem = builder.isRemoveItem(support)
    private val offsetY = builder.getOffsetY(support)
    private val quickReplace = builder.isQuickReplace(support)
    private val quickRetype = builder.isQuickRetype(support)
    private val noPhysics = builder.isNoPhysics(support)
    private val placeCooldown = builder.getCooldown(support)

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
        if (transform.position.distanceSquared(targetVec.x, targetVec.y + offsetY, targetVec.z) > range * range) {
            return false
        }

        return (blockTypeOverride != null && !removeItem) || DummyNpcWorldHelper.hasPlaceableSolidBlock(ref, store)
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

        val x = MathUtil.floor(targetVec.x)
        val y = MathUtil.floor(targetVec.y) + offsetY
        val z = MathUtil.floor(targetVec.z)

        if (DummyNpcWorldHelper.placeBlockLikePlayer(
                ref = ref,
                store = store,
                x = x,
                y = y,
                z = z,
                overrideBlockTypeKey = blockTypeOverride,
                removeItem = removeItem,
                quickReplace = quickReplace,
                quickRetype = quickRetype,
                noPhysics = noPhysics
            )
        ) {
            DummyNpcWorldHelper.playPlaceBlockAnimation(ref, store)
            cooldownRemaining = placeCooldown
        }
        return true
    }
}
