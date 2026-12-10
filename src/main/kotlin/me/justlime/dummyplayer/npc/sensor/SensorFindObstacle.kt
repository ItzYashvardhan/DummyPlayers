package me.justlime.dummyplayer.npc.sensor

import com.google.gson.JsonElement
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.math.util.MathUtil
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType
import com.hypixel.hytale.server.core.modules.block.BlockModule
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.modules.physics.util.PhysicsMath
import com.hypixel.hytale.server.core.universe.world.World
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.asset.builder.Builder
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport
import com.hypixel.hytale.server.npc.asset.builder.Feature
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder
import com.hypixel.hytale.server.npc.asset.builder.validators.DoubleRangeValidator
import com.hypixel.hytale.server.npc.corecomponents.SensorBase
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderSensorBase
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport
import com.hypixel.hytale.server.npc.instructions.Sensor
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider
import com.hypixel.hytale.server.npc.sensorinfo.PositionProvider
import me.justlime.dummyplayer.npc.DummyNpcWorldHelper
import org.joml.Vector3d

class BuilderSensorFindObstacle : BuilderSensorBase() {
    private val range = DoubleHolder()

    override fun getShortDescription(): String =
        "Detects a breakable non-container solid block obstructing the path ahead or bridge cell"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): Sensor = SensorFindObstacle(this, builderSupport)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): Builder<Sensor> {
        getDouble(
            data,
            "Range",
            range,
            1.35,
            DoubleRangeValidator.fromExclToIncl(0.0, 5.0),
            BuilderDescriptorState.Stable,
            "Forward distance to check for blocking blocks",
            null
        )
        provideFeature(Feature.Position)
        return this
    }

    fun getRange(support: BuilderSupport): Double = range.get(support.executionContext)
}

class SensorFindObstacle(
    builder: BuilderSensorFindObstacle,
    support: BuilderSupport
) : SensorBase(builder) {
    private val range = builder.getRange(support)
    private val positionProvider = PositionProvider()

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

        val transform = store.getComponent(ref, TransformComponent.getComponentType())
        if (transform == null) {
            positionProvider.clear()
            return false
        }

        val world = store.externalData.world
        val chunkStore = world.chunkStore
        val pos = transform.position
        val footY = MathUtil.floor(pos.y + 0.05)
        val session = DummyNpcWorldHelper.getBridgeSession(ref, store)

        // While sneak-bridging, check headroom over the current bridge cell so obstacles do not block crossing
        if (session != null && session.sneakBridging) {
            val cell = session.currentCell()
            if (cell != null) {
                for (y in (cell.y + 1)..(cell.y + 2)) {
                    if (isBreakableObstacle(world, cell.x, y, cell.z)) {
                        positionProvider.setTarget(cell.x + 0.5, y + 0.5, cell.z + 0.5)
                        return true
                    }
                }
            }
            positionProvider.clear()
            return false
        }

        // Otherwise check immediately in front of the dummy's body facing direction at chest/head height
        val yaw = transform.rotation.yaw()
        val fx = PhysicsMath.headingX(yaw).toDouble()
        val fz = PhysicsMath.headingZ(yaw).toDouble()

        val probeSteps = doubleArrayOf(0.75, range)
        for (dist in probeSteps) {
            val bx = MathUtil.floor(pos.x + fx * dist)
            val bz = MathUtil.floor(pos.z + fz * dist)
            if (bx == MathUtil.floor(pos.x) && bz == MathUtil.floor(pos.z)) continue

            for (y in (footY + 2) downTo (footY + 1)) {
                if (isBreakableObstacle(world, bx, y, bz)) {
                    positionProvider.setTarget(bx + 0.5, y + 0.5, bz + 0.5)
                    return true
                }
            }
        }

        positionProvider.clear()
        return false
    }

    private fun isBreakableObstacle(world: World, x: Int, y: Int, z: Int): Boolean {
        val chunkStore = world.chunkStore
        if (!DummyNpcWorldHelper.isSolidAt(chunkStore, x, y, z)) return false

        val blockType = DummyNpcWorldHelper.getBlockTypeAt(chunkStore, x, y, z) ?: return false
        if (blockType == BlockType.EMPTY || blockType == BlockType.UNKNOWN) return false
        if (!world.gameplayConfig.worldConfig.isBlockBreakingAllowed(blockType)) return false

        // Never destroy chests / item containers
        val sectionRef = chunkStore.getChunkSectionReferenceAtBlock(x, y, z) ?: return false
        if (!sectionRef.isValid) return false
        val blockRef = BlockModule.getBlockEntity(chunkStore.store, sectionRef, x, y, z)
        if (blockRef != null && chunkStore.store.getComponent(blockRef, ItemContainerBlock.getComponentType()) != null) {
            return false
        }
        return true
    }

    override fun getSensorInfo(): InfoProvider = positionProvider
}
