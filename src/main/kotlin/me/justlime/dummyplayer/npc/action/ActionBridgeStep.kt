package me.justlime.dummyplayer.npc.action

import com.google.gson.JsonElement
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.math.util.MathUtil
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
import java.util.EnumSet

class BuilderActionBridgeStep : BuilderActionBase() {
    private val placeInterval = DoubleHolder()

    override fun getShortDescription(): String = "Places the next 1x1 block along the locked bridge path"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): Action = ActionBridgeStep(this, builderSupport)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): BuilderActionBridgeStep {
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
        requireFeature(EnumSet.of(Feature.Position))
        requireInstructionType(InstructionType.NPCOnlyInstructions)
        return this
    }

    fun getPlaceInterval(support: BuilderSupport): Double = placeInterval.get(support.executionContext)
}

class ActionBridgeStep(
    builder: BuilderActionBridgeStep,
    support: BuilderSupport
) : ActionBase(builder) {
    private val placeInterval = builder.getPlaceInterval(support)
    private var cooldown = 0.0

    override fun canExecute(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        sensorInfo: InfoProvider?,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        cooldown = (cooldown - dt).coerceAtLeast(0.0)
        if (!super.canExecute(ref, executionSupport, sensorInfo, dt, store)) return false
        if (cooldown > 0.0) return false
        val session = DummyNpcWorldHelper.getBridgeSession(ref, store) ?: return false
        if (!session.sneakBridging) return false
        if (!DummyNpcWorldHelper.isDummyOnSolidGround(ref, store)) return false
        return DummyNpcWorldHelper.hasPlaceableSolidBlock(ref, store)
    }

    override fun execute(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        sensorInfo: InfoProvider?,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        super.execute(ref, executionSupport, sensorInfo, dt, store)

        val session = DummyNpcWorldHelper.getBridgeSession(ref, store) ?: return true
        if (!session.sneakBridging) return true
        if (!DummyNpcWorldHelper.isDummyOnSolidGround(ref, store)) {
            DummyNpcWorldHelper.clearBridgeSession(ref, store)
            return true
        }

        val transform = store.getComponent(ref, TransformComponent.getComponentType()) ?: return true
        val world = store.externalData.world
        val chunkStore = world.chunkStore
        val pos = transform.position
        val footY = MathUtil.floor(pos.y + 0.05)

        val cell = session.currentCell() ?: return true

        // Only place if this bridge cell does not already have solid ground within walkable step height
        if (!DummyNpcWorldHelper.hasSolidSupportInColumn(chunkStore, cell.x, cell.z, footY - 2, footY + 1) &&
            DummyNpcWorldHelper.isPassableAt(chunkStore, cell.x, cell.y, cell.z)
        ) {
            // Require dummy to sneak to the block outer edge/corner lip before placing
            val dx = (cell.x + 0.5) - pos.x
            val dz = (cell.z + 0.5) - pos.z
            if (dx * dx + dz * dz <= 0.95) {
                if (DummyNpcWorldHelper.placeBlockLikePlayer(ref, store, cell.x, cell.y, cell.z)) {
                    DummyNpcWorldHelper.playPlaceBlockAnimation(ref, store)
                    cooldown = placeInterval
                }
            }
        }
        return true
    }
}
