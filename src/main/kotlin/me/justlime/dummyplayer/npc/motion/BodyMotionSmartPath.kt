package me.justlime.dummyplayer.npc.motion

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.hypixel.hytale.component.ComponentAccessor
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.math.util.MathUtil
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.universe.world.World
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport
import com.hypixel.hytale.server.npc.asset.builder.Feature
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder
import com.hypixel.hytale.server.npc.asset.builder.validators.DoubleRangeValidator
import com.hypixel.hytale.server.npc.asset.builder.validators.DoubleSingleValidator
import com.hypixel.hytale.server.npc.corecomponents.BodyMotionBase
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderBodyMotionBase
import com.hypixel.hytale.server.npc.corecomponents.movement.BodyMotionFind
import com.hypixel.hytale.server.npc.corecomponents.movement.builders.BuilderBodyMotionFind
import com.hypixel.hytale.server.npc.components.NPCComponent
import com.hypixel.hytale.server.npc.instructions.BodyMotion
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport
import com.hypixel.hytale.server.npc.movement.NavState
import com.hypixel.hytale.server.npc.movement.Steering
import com.hypixel.hytale.server.npc.movement.controllers.MotionController
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider
import com.hypixel.hytale.server.npc.util.NPCPhysicsMath
import com.hypixel.hytale.server.npc.util.expression.ExecutionContext
import com.hypixel.hytale.server.npc.util.expression.Scope
import com.hypixel.hytale.server.npc.validators.NPCLoadTimeValidationHelper
import me.justlime.dummyplayer.npc.DummyNpcWorldHelper
import me.justlime.dummyplayer.npc.VoxelPathfinder
import org.joml.Vector3d
import kotlin.math.abs
import kotlin.math.hypot

class BuilderBodyMotionSmartPath : BuilderBodyMotionBase() {
    private val walkSpeed = DoubleHolder()
    private val sneakSpeed = DoubleHolder()
    private val stopDistance = DoubleHolder()
    private val jumpChance = DoubleHolder()
    private val allowBridge = BooleanHolder()
    private val allowBreak = BooleanHolder()
    private val replanInterval = DoubleHolder()
    private var nativeSeekBuilder: BuilderBodyMotionFind? = null

    override fun getShortDescription(): String =
        "Hybrid navigator using Hytale built-in Seek pathfinding on walkable terrain and VoxelPathfinder for parkour jumps, bridging, climbing, and wall breaking"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): BodyMotion {
        val seek = nativeSeekBuilder?.build(builderSupport)
        return BodyMotionSmartPath(this, builderSupport, seek)
    }

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): BuilderBodyMotionSmartPath {
        getDouble(
            data,
            "WalkSpeed",
            walkSpeed,
            0.85,
            DoubleRangeValidator.fromExclToIncl(0.0, 1.5),
            BuilderDescriptorState.Stable,
            "Relative horizontal speed while walking and approaching jumps",
            null
        )
        getDouble(
            data,
            "SneakSpeed",
            sneakSpeed,
            0.42,
            DoubleRangeValidator.fromExclToIncl(0.0, 1.0),
            BuilderDescriptorState.Stable,
            "Relative horizontal speed while crouching backward at bridge edges",
            null
        )
        getDouble(
            data,
            "StopDistance",
            stopDistance,
            2.1,
            DoubleSingleValidator.greater0(),
            BuilderDescriptorState.Stable,
            "Distance to destination at which pathing yields to melee combat/arrival",
            null
        )
        getDouble(
            data,
            "JumpChance",
            jumpChance,
            0.75,
            DoubleRangeValidator.between(0.0, 1.0),
            BuilderDescriptorState.Stable,
            "Probability (0..1) of parkour-jumping across a clearable gap instead of bridging it",
            null
        )
        getBoolean(
            data,
            "AllowBridge",
            allowBridge,
            true,
            BuilderDescriptorState.Stable,
            "Whether fallback A* may bridge gaps, staircase-climb, or pillar up when carrying solid blocks",
            null
        )
        getBoolean(
            data,
            "AllowBreak",
            allowBreak,
            true,
            BuilderDescriptorState.Stable,
            "Whether fallback A* may break obstructing solid blocks when detours are longer",
            null
        )
        getDouble(
            data,
            "ReplanInterval",
            replanInterval,
            2.5,
            DoubleSingleValidator.greater0(),
            BuilderDescriptorState.Stable,
            "Minimum interval between fallback A* replans when target moves significantly",
            null
        )

        if (!isCreatingSchema && !isCreatingDescriptor) {
            val seekJson = JsonObject().apply {
                addProperty("RelativeSpeed", 0.9)
                addProperty("StopDistance", 1.8)
                addProperty("SlowDownDistance", 3.5)
                addProperty("AbortDistance", 140.0)
                addProperty("UseSteering", true)
                addProperty("UsePathfinder", true)
                addProperty("SkipSteering", true)
                addProperty("BuildOptimisedPath", true)
                addProperty("PathSmoothing", 2)
                addProperty("StepsPerTick", 80)
                addProperty("MaxPathLength", 220)
                addProperty("MaxOpenNodes", 400)
                addProperty("MaxTotalNodes", 1500)
                add("HeightDifference", JsonArray().apply { add(-2.0); add(2.0) })
                add("ThrottleDelayRange", JsonArray().apply { add(0.15); add(0.3) })
                addProperty("ThrottleIgnoreCount", 1)
            }
            nativeSeekBuilder = BuilderBodyMotionFind().apply {
                readConfig(
                    this@BuilderBodyMotionSmartPath,
                    seekJson,
                    this@BuilderBodyMotionSmartPath.builderManager,
                    this@BuilderBodyMotionSmartPath.builderParameters,
                    this@BuilderBodyMotionSmartPath.validationHelper
                )
            }
        }

        requireFeature(Feature.AnyPosition)
        return this
    }

    override fun validate(
        configName: String?,
        validationHelper: NPCLoadTimeValidationHelper,
        context: ExecutionContext?,
        globalScope: Scope?,
        errors: MutableList<String>
    ): Boolean {
        val baseOk = super.validate(configName, validationHelper, context, globalScope, errors)
        val seekOk = nativeSeekBuilder?.validate(configName, validationHelper, context, globalScope, errors) ?: true
        return baseOk && seekOk
    }

    fun getWalkSpeed(support: BuilderSupport): Double = walkSpeed.get(support.executionContext)

    fun getSneakSpeed(support: BuilderSupport): Double = sneakSpeed.get(support.executionContext)

    fun getStopDistance(support: BuilderSupport): Double = stopDistance.get(support.executionContext)

    fun getJumpChance(support: BuilderSupport): Double = jumpChance.get(support.executionContext)

    fun isAllowBridge(support: BuilderSupport): Boolean = allowBridge.get(support.executionContext)

    fun isAllowBreak(support: BuilderSupport): Boolean = allowBreak.get(support.executionContext)

    fun getReplanInterval(support: BuilderSupport): Double = replanInterval.get(support.executionContext)
}

class BodyMotionSmartPath(
    builder: BuilderBodyMotionSmartPath,
    support: BuilderSupport,
    private val nativeSeek: BodyMotionFind?
) : BodyMotionBase(builder) {
    private val walkSpeed = builder.getWalkSpeed(support)
    private val sneakSpeed = builder.getSneakSpeed(support)
    private val stopDistanceSq = builder.getStopDistance(support).let { it * it }
    private val jumpChance = builder.getJumpChance(support)
    private val allowBridge = builder.isAllowBridge(support)
    private val allowBreak = builder.isAllowBreak(support)
    private val replanInterval = builder.getReplanInterval(support)
    private val targetVec = Vector3d()

    override fun registerWithSupport(executionSupport: ExecutionSupport) {
        super.registerWithSupport(executionSupport)
        nativeSeek?.registerWithSupport(executionSupport)
    }

    override fun loaded(executionSupport: ExecutionSupport) {
        super.loaded(executionSupport)
        nativeSeek?.loaded(executionSupport)
    }

    override fun spawned(executionSupport: ExecutionSupport) {
        super.spawned(executionSupport)
        nativeSeek?.spawned(executionSupport)
    }

    override fun unloaded(executionSupport: ExecutionSupport) {
        nativeSeek?.unloaded(executionSupport)
        super.unloaded(executionSupport)
    }

    override fun removed(executionSupport: ExecutionSupport) {
        nativeSeek?.removed(executionSupport)
        super.removed(executionSupport)
    }

    override fun teleported(executionSupport: ExecutionSupport, from: World, to: World) {
        super.teleported(executionSupport, from, to)
        nativeSeek?.teleported(executionSupport, from, to)
    }

    override fun motionControllerChanged(
        ref: Ref<EntityStore>?,
        npcComponent: NPCComponent,
        motionController: MotionController?,
        componentAccessor: ComponentAccessor<EntityStore>?
    ) {
        super.motionControllerChanged(ref, npcComponent, motionController, componentAccessor)
        nativeSeek?.motionControllerChanged(ref, npcComponent, motionController, componentAccessor)
    }

    override fun activate(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        componentAccessor: ComponentAccessor<EntityStore>
    ) {
        super.activate(ref, executionSupport, componentAccessor)
        nativeSeek?.activate(ref, executionSupport, componentAccessor)
        val session = VoxelPathfinder.getOrCreateSession(ref, componentAccessor)
        if (session != null) {
            session.invalidatePath()
            session.useNativeSeek = nativeSeek != null
            session.nativeStallTimer = 0.0
            componentAccessor.getComponent(ref, TransformComponent.getComponentType())?.position?.let {
                session.lastNativePos.set(it)
            }
        }
    }

    override fun deactivate(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        componentAccessor: ComponentAccessor<EntityStore>
    ) {
        nativeSeek?.deactivate(ref, executionSupport, componentAccessor)
        VoxelPathfinder.clearSession(ref, componentAccessor)
        super.deactivate(ref, executionSupport, componentAccessor)
    }

    override fun computeSteering(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        sensorInfo: InfoProvider?,
        dt: Double,
        desiredSteering: Steering,
        componentAccessor: ComponentAccessor<EntityStore>
    ): Boolean {
        val posProvider = sensorInfo?.positionProvider
        if (sensorInfo == null || !sensorInfo.hasPosition() || posProvider == null || !posProvider.providePosition(targetVec)) {
            VoxelPathfinder.clearSession(ref, componentAccessor)
            desiredSteering.clear()
            return false
        }

        val transform = componentAccessor.getComponent(ref, TransformComponent.getComponentType())
        if (transform == null) {
            desiredSteering.clear()
            return false
        }

        val pos = transform.position
        val dxGoal = targetVec.x - pos.x
        val dyGoal = targetVec.y - pos.y
        val dzGoal = targetVec.z - pos.z
        val distGoalSqXZ = dxGoal * dxGoal + dzGoal * dzGoal

        // Arrived in melee / destination envelope (must also match vertical height!)
        if (distGoalSqXZ <= stopDistanceSq && abs(dyGoal) <= 2.2) {
            VoxelPathfinder.clearSession(ref, componentAccessor)
            DummyNpcWorldHelper.equipBestWeaponForCombat(ref, componentAccessor)
            desiredSteering.clearTranslation()
            if (distGoalSqXZ > 1e-4) {
                desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(dxGoal, dzGoal, transform.rotation.yaw()))
            }
            return true
        }

        val session = VoxelPathfinder.getOrCreateSession(ref, componentAccessor) ?: return false
        session.replanCooldown = (session.replanCooldown - dt).coerceAtLeast(0.0)
        session.breakCooldown = (session.breakCooldown - dt).coerceAtLeast(0.0)
        session.bridgeCooldown = (session.bridgeCooldown - dt).coerceAtLeast(0.0)
        session.weaponEquipCooldown = (session.weaponEquipCooldown - dt).coerceAtLeast(0.0)

        val mc = executionSupport.motionContextSupport.activeMotionController
        val onSolidGround = DummyNpcWorldHelper.isDummyOnSolidGround(ref, componentAccessor)

        // 1. Try Hytale's built-in BodyMotionFind (Seek) first for walkable ground, slopes, and normal detours
        if (nativeSeek != null && session.useNativeSeek && session.currentStep() == null) {
            DummyNpcWorldHelper.setCrouching(ref, componentAccessor, false)
            if (session.weaponEquipCooldown <= 0.0) {
                DummyNpcWorldHelper.equipBestWeaponForCombat(ref, componentAccessor)
                session.weaponEquipCooldown = 0.5
            }

            if (pos.distanceSquared(session.lastNativePos) > 0.09) {
                session.nativeStallTimer = 0.0
                session.lastNativePos.set(pos)
            } else {
                session.nativeStallTimer += dt
            }

            val seekResult = nativeSeek.computeSteering(ref, executionSupport, sensorInfo, dt, desiredSteering, componentAccessor)
            val navState = mc?.navState
            val highElevationNeed = (dyGoal > 1.8 && (distGoalSqXZ <= 64.0 || session.nativeStallTimer > 0.35)) ||
                (dyGoal < -2.5 && distGoalSqXZ <= 36.0 && session.nativeStallTimer > 0.45)
            val nativeFailed = (!seekResult && navState != NavState.AT_GOAL) ||
                navState == NavState.BLOCKED ||
                navState == NavState.ABORTED ||
                (mc?.throttleDuration ?: 0.0) > 0.25 ||
                session.nativeStallTimer > 1.2 ||
                highElevationNeed

            if (!nativeFailed) {
                return seekResult
            }

            // Native Seek cannot reach (gap, wall, +10 block tower) -> hand off to VoxelPathfinder
            session.useNativeSeek = false
            session.nativeStallTimer = 0.0
            session.invalidatePath()
            nativeSeek.deactivate(ref, executionSupport, componentAccessor)
        }

        // 2. Fallback / obstacle-solving 3D Voxel A* (parkour jump, sneak-bridge, staircase/pillar climb, block break)
        val curStepBefore = session.currentStep()
        if (pos.distanceSquared(session.lastProgressPos) > 0.04) {
            session.stuckTimer = 0.0
            session.lastProgressPos.set(pos)
        } else {
            session.stuckTimer += dt
        }

        val goalShifted = session.targetPos.distanceSquared(targetVec) > 25.0
        val inMidJump = curStepBefore?.type == VoxelPathfinder.StepType.JUMP && session.jumpLaunched
        val inMidMantle = curStepBefore?.type == VoxelPathfinder.StepType.MANTLE && session.jumpLaunched
        val inPillarJump = curStepBefore?.type == VoxelPathfinder.StepType.BRIDGE &&
            curStepBefore.destX == curStepBefore.anchorX &&
            curStepBefore.destZ == curStepBefore.anchorZ &&
            session.jumpLaunched

        val needsPlan = curStepBefore == null ||
            (goalShifted && session.replanCooldown <= 0.0 && !inMidJump && !inMidMantle && !inPillarJump) ||
            (session.stuckTimer > 2.6 && !inMidJump && !inMidMantle && !inPillarJump)

        val world = componentAccessor.getExternalData().world
        val chunkStore = world.chunkStore

        if (needsPlan && onSolidGround) {
            if (session.stuckTimer > 2.6 && curStepBefore != null && curStepBefore.type == VoxelPathfinder.StepType.JUMP) {
                val gapKey = ((curStepBefore.destX.toLong() and 0xFFFFFFL) shl 40) or
                    ((curStepBefore.anchorFootY.toLong() and 0xFFFFL) shl 24) or
                    (curStepBefore.destZ.toLong() and 0xFFFFFFL)
                session.gapJumpDecisions[gapKey] = false
            }

            val blockCount = DummyNpcWorldHelper.countPlaceableSolidBlocks(ref, componentAccessor)
            val hasBlocks = blockCount > 0
            val canBridge = allowBridge && hasBlocks
            val plan = VoxelPathfinder.findPath(
                world = world,
                startPos = pos,
                goalPos = targetVec,
                allowBridge = canBridge,
                allowBreak = allowBreak,
                jumpChance = jumpChance,
                gapJumpCache = session.gapJumpDecisions,
                breakerRef = ref,
                accessor = componentAccessor
            )

            val bridgeStepsNeeded = plan.steps.count { it.type == VoxelPathfinder.StepType.BRIDGE }
            if (allowBridge && !hasBlocks && !plan.reachedGoal) {
                val probeWithBlocks = VoxelPathfinder.findPath(
                    world = world,
                    startPos = pos,
                    goalPos = targetVec,
                    allowBridge = true,
                    allowBreak = allowBreak,
                    jumpChance = jumpChance,
                    gapJumpCache = session.gapJumpDecisions,
                    breakerRef = ref,
                    accessor = componentAccessor
                )
                session.needsBlocksForPath = probeWithBlocks.reachedGoal ||
                    (probeWithBlocks.bestEndDistSq + 16.0 < plan.bestEndDistSq)
            } else {
                session.needsBlocksForPath = allowBridge && bridgeStepsNeeded > blockCount
            }

            session.targetPos.set(targetVec)
            session.steps = plan.steps
            session.stepIndex = 0
            session.replanCooldown = replanInterval
            session.resetProgress(pos)
            if (session.gapJumpDecisions.size > 256) {
                session.gapJumpDecisions.clear()
            }
        }

        // Advance completed WALK steps sequentially
        while (true) {
            val step = session.currentStep() ?: break
            if (step.type == VoxelPathfinder.StepType.WALK) {
                val dx = (step.destX + 0.5) - pos.x
                val dz = (step.destZ + 0.5) - pos.z
                if (dx * dx + dz * dz <= 0.25 && abs(pos.y - step.destFootY) <= 1.25) {
                    session.stepIndex++
                    session.resetProgress(pos)
                    continue
                }
            }
            break
        }

        val step = session.currentStep()
        if (step == null) {
            DummyNpcWorldHelper.setCrouching(ref, componentAccessor, false)
            // Once obstacle plan finishes on solid ground, return control to native Hytale Seek
            if (nativeSeek != null && onSolidGround) {
                session.useNativeSeek = true
                session.nativeStallTimer = 0.0
                session.lastNativePos.set(pos)
                nativeSeek.activate(ref, executionSupport, componentAccessor)
            }
            desiredSteering.clearTranslation()
            return true
        }

        if ((step.type == VoxelPathfinder.StepType.WALK || step.type == VoxelPathfinder.StepType.JUMP) &&
            session.weaponEquipCooldown <= 0.0
        ) {
            DummyNpcWorldHelper.equipBestWeaponForCombat(ref, componentAccessor)
            session.weaponEquipCooldown = 0.5
        }

        return when (step.type) {
            VoxelPathfinder.StepType.WALK -> steerWalk(
                ref, pos, step, transform.rotation.yaw(), chunkStore, session, executionSupport, desiredSteering, componentAccessor
            )
            VoxelPathfinder.StepType.JUMP -> steerJump(
                ref, pos, step, dt, onSolidGround, transform.rotation.yaw(), chunkStore, session, desiredSteering, componentAccessor
            )
            VoxelPathfinder.StepType.MANTLE -> steerMantle(
                ref, pos, step, dt, onSolidGround, transform.rotation.yaw(), chunkStore, session, desiredSteering, componentAccessor
            )
            VoxelPathfinder.StepType.BRIDGE -> steerBridge(
                ref, pos, step, dt, onSolidGround, transform.rotation.yaw(), chunkStore, session, desiredSteering, componentAccessor
            )
            VoxelPathfinder.StepType.BREAK -> steerBreak(
                ref, pos, step, transform.rotation.yaw(), chunkStore, session, desiredSteering, componentAccessor
            )
        }
    }

    private fun steerWalk(
        ref: Ref<EntityStore>,
        pos: Vector3d,
        step: VoxelPathfinder.PathStep,
        currentYaw: Float,
        chunkStore: ChunkStore,
        session: VoxelPathfinder.SmartPathSession,
        executionSupport: ExecutionSupport,
        desiredSteering: Steering,
        accessor: ComponentAccessor<EntityStore>
    ): Boolean {
        DummyNpcWorldHelper.setCrouching(ref, accessor, false)

        if (!DummyNpcWorldHelper.isStandable(chunkStore, step.destX, step.destFootY - 1, step.destZ)) {
            session.invalidatePath()
            desiredSteering.clearTranslation()
            return true
        }

        // If we are walking smoothly along normal terrain and remaining steps are WALK-only for >= 4 steps, hand back to native Seek
        if (nativeSeek != null && hasRunOfWalkSteps(session, 5)) {
            session.invalidatePath()
            session.useNativeSeek = true
            session.nativeStallTimer = 0.0
            session.lastNativePos.set(pos)
            nativeSeek.activate(ref, executionSupport, accessor)
            desiredSteering.clearTranslation()
            return true
        }

        val dx = (step.destX + 0.5) - pos.x
        val dz = (step.destZ + 0.5) - pos.z
        val dist = hypot(dx, dz)
        if (dist < 1e-4) {
            session.stepIndex++
            session.resetProgress(pos)
            desiredSteering.clearTranslation()
            return true
        }

        val dirX = dx / dist
        val dirZ = dz / dist
        desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(dirX, dirZ, currentYaw))
        desiredSteering.setTranslation(dirX * walkSpeed, 0.0, dirZ * walkSpeed)
        return true
    }

    private fun hasRunOfWalkSteps(session: VoxelPathfinder.SmartPathSession, count: Int): Boolean {
        val remaining = session.steps.size - session.stepIndex
        if (remaining < count) return false
        for (i in session.stepIndex until session.stepIndex + count) {
            if (session.steps[i].type != VoxelPathfinder.StepType.WALK) return false
        }
        return true
    }

    private fun steerJump(
        ref: Ref<EntityStore>,
        pos: Vector3d,
        step: VoxelPathfinder.PathStep,
        dt: Double,
        onSolidGround: Boolean,
        currentYaw: Float,
        chunkStore: ChunkStore,
        session: VoxelPathfinder.SmartPathSession,
        desiredSteering: Steering,
        accessor: ComponentAccessor<EntityStore>
    ): Boolean {
        DummyNpcWorldHelper.setCrouching(ref, accessor, false)

        val destCenterX = step.destX + 0.5
        val destCenterZ = step.destZ + 0.5
        val toDestDx = destCenterX - pos.x
        val toDestDz = destCenterZ - pos.z
        val toDestDist = hypot(toDestDx, toDestDz)

        if (!session.jumpLaunched) {
            if (!onSolidGround) {
                session.invalidatePath()
                desiredSteering.clearTranslation()
                return true
            }

            // Re-verify gap, headroom, AND landing right before jumping (handles newly placed blocks!)
            if (!isJumpStepValid(chunkStore, step)) {
                session.invalidatePath()
                desiredSteering.clearTranslation()
                return true
            }

            val stepDirX = (step.destX - step.anchorX).toDouble()
            val stepDirZ = (step.destZ - step.anchorZ).toDouble()
            val stepDirLen = hypot(stepDirX, stepDirZ).coerceAtLeast(1.0)
            val ux = stepDirX / stepDirLen
            val uz = stepDirZ / stepDirLen

            val targetYaw = NPCPhysicsMath.headingFromDirection(ux, uz, currentYaw)
            desiredSteering.setYaw(targetYaw)

            // Wait until facing cleanly along the jump axis before taking off
            val turnRemaining = abs(NPCPhysicsMath.turnAngle(currentYaw, targetYaw))
            val takeoffX = step.anchorX + 0.5 + ux * 0.25
            val takeoffZ = step.anchorZ + 0.5 + uz * 0.25
            val tdx = takeoffX - pos.x
            val tdz = takeoffZ - pos.z
            val tDist = hypot(tdx, tdz)

            if (tDist > 0.20) {
                desiredSteering.setTranslation((tdx / tDist) * walkSpeed, 0.0, (tdz / tDist) * walkSpeed)
                return true
            }
            if (turnRemaining > 0.35) {
                desiredSteering.clearTranslation()
                return true
            }

            // Final re-check immediately at takeoff instant
            if (!isJumpStepValid(chunkStore, step)) {
                session.invalidatePath()
                desiredSteering.clearTranslation()
                return true
            }

            val dy = step.destFootY - pos.y
            val jumpVy = if (dy > 0.25) 12.8 else 12.0
            val estFlightSeconds = (2.0 * jumpVy / 32.0) * if (dy > 0.25) 0.72 else 0.92
            val jumpHoriz = ((toDestDist / (estFlightSeconds * 0.86)) * 1.12).coerceIn(3.8, 10.8)

            if (DummyNpcWorldHelper.triggerPlayerJump(ref, accessor, ux, uz, jumpHoriz, jumpVy)) {
                session.jumpLaunched = true
                session.jumpElapsed = 0.0
                session.stuckTimer = 0.0
            }
            desiredSteering.setTranslation(ux * walkSpeed, 0.0, uz * walkSpeed)
            return true
        }

        // Mid-air / landing tracking
        session.jumpElapsed += dt
        if (toDestDist > 1e-4) {
            val dirX = toDestDx / toDestDist
            val dirZ = toDestDz / toDestDist
            desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(dirX, dirZ, currentYaw))
            desiredSteering.setTranslation(dirX * walkSpeed, 0.0, dirZ * walkSpeed)
        }

        // Prevent overshooting narrow 1-block landing pads once centered directly above the target pad
        if (session.jumpElapsed > 0.22 && toDestDist <= 0.32 && pos.y >= step.destFootY - 0.15) {
            DummyNpcWorldHelper.clearJumpHorizontalMomentum(ref, accessor)
        }

        if (onSolidGround && session.jumpElapsed > 0.20) {
            DummyNpcWorldHelper.clearJumpHorizontalMomentum(ref, accessor)
            if (toDestDist <= 0.85 && abs(pos.y - step.destFootY) <= 1.25) {
                session.stepIndex++
                session.resetProgress(pos)
            } else if (session.jumpElapsed > 0.35) {
                session.invalidatePath()
            }
        } else if (session.jumpElapsed > 2.2) {
            DummyNpcWorldHelper.clearJumpHorizontalMomentum(ref, accessor)
            session.invalidatePath()
        }
        return true
    }

    private fun isJumpStepValid(chunkStore: ChunkStore, step: VoxelPathfinder.PathStep): Boolean {
        if (!DummyNpcWorldHelper.isPassableAt(chunkStore, step.anchorX, step.anchorFootY + 2, step.anchorZ) ||
            !DummyNpcWorldHelper.isPassableAt(chunkStore, step.anchorX, step.anchorFootY + 3, step.anchorZ)
        ) {
            return false
        }
        if (!DummyNpcWorldHelper.isStandable(chunkStore, step.destX, step.destFootY - 1, step.destZ)) {
            return false
        }
        val dx = step.destX - step.anchorX
        val dz = step.destZ - step.anchorZ
        val steps = kotlin.math.max(abs(dx), abs(dz))
        val minY = kotlin.math.min(step.anchorFootY, step.destFootY)
        val maxY = kotlin.math.max(step.anchorFootY + 3, step.destFootY + 2)
        for (i in 1 until steps) {
            val mx = step.anchorX + (dx * i) / steps
            val mz = step.anchorZ + (dz * i) / steps
            for (y in minY..maxY) {
                if (!DummyNpcWorldHelper.isPassableAt(chunkStore, mx, y, mz)) return false
            }
        }
        for (y in (step.destFootY + 2)..maxY) {
            if (!DummyNpcWorldHelper.isPassableAt(chunkStore, step.destX, y, step.destZ)) return false
        }
        return true
    }

    private fun steerMantle(
        ref: Ref<EntityStore>,
        pos: Vector3d,
        step: VoxelPathfinder.PathStep,
        dt: Double,
        onSolidGround: Boolean,
        currentYaw: Float,
        chunkStore: ChunkStore,
        session: VoxelPathfinder.SmartPathSession,
        desiredSteering: Steering,
        accessor: ComponentAccessor<EntityStore>
    ): Boolean {
        DummyNpcWorldHelper.setCrouching(ref, accessor, false)

        val destCenterX = step.destX + 0.5
        val destCenterZ = step.destZ + 0.5
        val toDestDx = destCenterX - pos.x
        val toDestDz = destCenterZ - pos.z
        val toDestDist = hypot(toDestDx, toDestDz)

        val dirX = (step.destX - step.anchorX).toDouble()
        val dirZ = (step.destZ - step.anchorZ).toDouble()
        val dirLen = hypot(dirX, dirZ).coerceAtLeast(1.0)
        val ux = dirX / dirLen
        val uz = dirZ / dirLen

        if (!session.jumpLaunched) {
            if (!onSolidGround || !DummyNpcWorldHelper.isStandable(chunkStore, step.destX, step.destFootY - 1, step.destZ)) {
                session.invalidatePath()
                desiredSteering.clearTranslation()
                return true
            }
            for (y in (step.anchorFootY + 2)..(step.destFootY + 1)) {
                if (!DummyNpcWorldHelper.isPassableAt(chunkStore, step.anchorX, y, step.anchorZ)) {
                    session.invalidatePath()
                    desiredSteering.clearTranslation()
                    return true
                }
            }

            val baseWallX = step.anchorX + 0.5 + ux * 0.15
            val baseWallZ = step.anchorZ + 0.5 + uz * 0.15
            val bdx = baseWallX - pos.x
            val bdz = baseWallZ - pos.z
            val bDist = hypot(bdx, bdz)

            val targetYaw = NPCPhysicsMath.headingFromDirection(ux, uz, currentYaw)
            desiredSteering.setYaw(targetYaw)
            if (bDist > 0.14) {
                desiredSteering.setTranslation((bdx / bDist) * walkSpeed, 0.0, (bdz / bDist) * walkSpeed)
                return true
            }
            if (abs(NPCPhysicsMath.turnAngle(currentYaw, targetYaw)) > 0.45) {
                desiredSteering.clearTranslation()
                return true
            }

            val dy = (step.destFootY - step.anchorFootY).coerceIn(2, 4)
            val climbVy = when (dy) {
                2 -> 13.8
                3 -> 16.8
                else -> 19.6
            }
            // Climb straight UP past destFootY first with zero horizontal wall collision, then pull over the top ledge
            if (DummyNpcWorldHelper.triggerHandMantleClimb(ref, accessor, 0.0, 0.0, 0.0, climbVy, dy)) {
                session.jumpLaunched = true
                session.jumpElapsed = 0.0
                session.mantleCompletedClimb = false
                session.stuckTimer = 0.0
            }
            desiredSteering.clearTranslation()
            return true
        }

        session.jumpElapsed += dt
        desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(ux, uz, currentYaw))

        // Only pull forward onto the ledge once feet have actually cleared destFootY (+0.03)
        if (!session.mantleCompletedClimb && pos.y >= step.destFootY + 0.03) {
            session.mantleCompletedClimb = true
            DummyNpcWorldHelper.finishHandMantleClimb(ref, accessor, ux, uz)
        }

        if (session.mantleCompletedClimb) {
            if (toDestDist > 1e-4) {
                desiredSteering.setTranslation((toDestDx / toDestDist) * walkSpeed, 0.0, (toDestDz / toDestDist) * walkSpeed)
            }
            if (pos.y >= step.destFootY - 0.05 && toDestDist <= 0.35) {
                DummyNpcWorldHelper.clearJumpHorizontalMomentum(ref, accessor)
            }
        }

        if (onSolidGround && ((session.mantleCompletedClimb && session.jumpElapsed > 0.18) || session.jumpElapsed > 0.55)) {
            DummyNpcWorldHelper.clearClimbingState(ref, accessor)
            DummyNpcWorldHelper.clearJumpHorizontalMomentum(ref, accessor)
            if (toDestDist <= 0.85 && abs(pos.y - step.destFootY) <= 1.2) {
                session.stepIndex++
                session.resetProgress(pos)
            } else {
                session.invalidatePath()
            }
        } else if (session.jumpElapsed > 2.2) {
            DummyNpcWorldHelper.clearClimbingState(ref, accessor)
            DummyNpcWorldHelper.clearJumpHorizontalMomentum(ref, accessor)
            session.invalidatePath()
        }
        return true
    }

    private fun steerBridge(
        ref: Ref<EntityStore>,
        pos: Vector3d,
        step: VoxelPathfinder.PathStep,
        dt: Double,
        onSolidGround: Boolean,
        currentYaw: Float,
        chunkStore: ChunkStore,
        session: VoxelPathfinder.SmartPathSession,
        desiredSteering: Steering,
        accessor: ComponentAccessor<EntityStore>
    ): Boolean {
        val blockPos = step.auxBlock ?: run {
            session.stepIndex++
            session.resetProgress(pos)
            return true
        }

        // Case 1: Pillar straight up (+1 Y on same column)
        val isPillarUp = step.destX == step.anchorX && step.destZ == step.anchorZ && step.destFootY > step.anchorFootY
        if (isPillarUp) {
            DummyNpcWorldHelper.setCrouching(ref, accessor, false)
            val blockSolid = DummyNpcWorldHelper.isSolidAt(chunkStore, blockPos.x, blockPos.y, blockPos.z)
            if (blockSolid && pos.y >= step.destFootY - 0.25 && onSolidGround) {
                session.stepIndex++
                session.resetProgress(pos)
                desiredSteering.clearTranslation()
                return true
            }

            val cx = step.anchorX + 0.5
            val cz = step.anchorZ + 0.5
            val cdx = cx - pos.x
            val cdz = cz - pos.z
            val cDist = hypot(cdx, cdz)

            if (!session.jumpLaunched) {
                if (!onSolidGround) {
                    session.invalidatePath()
                    desiredSteering.clearTranslation()
                    return true
                }
                if (cDist > 0.25) {
                    desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(cdx, cdz, currentYaw))
                    desiredSteering.setTranslation((cdx / cDist) * sneakSpeed, 0.0, (cdz / cDist) * sneakSpeed)
                    return true
                }
                if (DummyNpcWorldHelper.triggerPlayerJump(ref, accessor, 0.0, 0.0, 0.0, 11.4)) {
                    session.jumpLaunched = true
                    session.jumpElapsed = 0.0
                }
            } else {
                session.jumpElapsed += dt
                if ((onSolidGround && session.jumpElapsed > 0.22) || session.jumpElapsed > 1.5) {
                    session.jumpLaunched = false
                    session.jumpElapsed = 0.0
                    if (!blockSolid) {
                        session.invalidatePath()
                    }
                }
            }
            desiredSteering.clearTranslation()
            return true
        }

        // Case 2 & 3 (Staircase step-up or Flat sneak-bridge): strictly abort if falling / ground underneath destroyed
        if (!onSolidGround) {
            session.invalidatePath()
            DummyNpcWorldHelper.setCrouching(ref, accessor, false)
            desiredSteering.clearTranslation()
            return true
        }

        val isStaircaseUp = step.destFootY > step.anchorFootY
        val blockPlaced = DummyNpcWorldHelper.isSolidAt(chunkStore, blockPos.x, blockPos.y, blockPos.z)

        if (isStaircaseUp) {
            DummyNpcWorldHelper.setCrouching(ref, accessor, false)
            val destCenterX = step.destX + 0.5
            val destCenterZ = step.destZ + 0.5
            val toDestDx = destCenterX - pos.x
            val toDestDz = destCenterZ - pos.z
            val toDestDist = hypot(toDestDx, toDestDz)

            if (!blockPlaced) {
                // Stand safely centered inside anchor so hitbox never intersects the knee-level block we're placing
                val anchorCenterX = step.anchorX + 0.5
                val anchorCenterZ = step.anchorZ + 0.5
                val adx = anchorCenterX - pos.x
                val adz = anchorCenterZ - pos.z
                val aDist = hypot(adx, adz)
                val faceX = (step.destX - step.anchorX).toDouble()
                val faceZ = (step.destZ - step.anchorZ).toDouble()
                desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(faceX, faceZ, currentYaw))
                if (aDist > 0.22) {
                    desiredSteering.setTranslation((adx / aDist) * walkSpeed, 0.0, (adz / aDist) * walkSpeed)
                } else {
                    desiredSteering.clearTranslation()
                }
                return true
            }

            // Block placed at knee level -> walk forward & up onto it (MaxClimbHeight = 1.5 climbs 1.0 seamlessly)
            if (toDestDist <= 0.36 && abs(pos.y - step.destFootY) <= 1.15) {
                session.stepIndex++
                session.resetProgress(pos)
                desiredSteering.clearTranslation()
                return true
            }
            if (toDestDist > 1e-4) {
                val ux = toDestDx / toDestDist
                val uz = toDestDz / toDestDist
                desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(ux, uz, currentYaw))
                desiredSteering.setTranslation(ux * walkSpeed, 0.0, uz * walkSpeed)
            }
            return true
        }

        // Case 3: Flat 1xN sneak-bridging backward right at the outer block edge/corner
        DummyNpcWorldHelper.setCrouching(ref, accessor, true)

        val destCenterX = step.destX + 0.5
        val destCenterZ = step.destZ + 0.5
        val stepDx = destCenterX - pos.x
        val stepDz = destCenterZ - pos.z
        val stepDist = hypot(stepDx, stepDz)

        val moveX = if (stepDist > 1e-4) stepDx / stepDist else (step.destX - step.anchorX).toDouble()
        val moveZ = if (stepDist > 1e-4) stepDz / stepDist else (step.destZ - step.anchorZ).toDouble()

        val backwardYaw = NPCPhysicsMath.headingFromDirection(-moveX, -moveZ, currentYaw)
        desiredSteering.setYaw(backwardYaw)

        val turnRemaining = abs(NPCPhysicsMath.turnAngle(currentYaw, backwardYaw))
        if (turnRemaining > 0.65) {
            desiredSteering.clearTranslation()
            return true
        }

        if (!blockPlaced) {
            // If stuck trying to place (e.g. slight hitbox dip), pull slightly toward anchor center to free placement box
            val edgePoint = DummyNpcWorldHelper.computeSneakEdgePoint(step.anchorX, step.anchorZ, step.destX, step.destZ)
            val aimX = if (session.stuckTimer > 1.0) step.anchorX + 0.5 + (edgePoint.x - (step.anchorX + 0.5)) * 0.72 else edgePoint.x
            val aimZ = if (session.stuckTimer > 1.0) step.anchorZ + 0.5 + (edgePoint.z - (step.anchorZ + 0.5)) * 0.72 else edgePoint.z
            val edgeDx = aimX - pos.x
            val edgeDz = aimZ - pos.z
            val edgeDist = hypot(edgeDx, edgeDz)
            if (edgeDist > 0.12) {
                desiredSteering.setTranslation((edgeDx / edgeDist) * sneakSpeed, 0.0, (edgeDz / edgeDist) * sneakSpeed)
            } else {
                desiredSteering.clearTranslation()
            }
            return true
        }

        val standingOnDest = MathUtil.floor(pos.x) == step.destX &&
            MathUtil.floor(pos.z) == step.destZ &&
            onSolidGround &&
            abs(pos.y - step.destFootY) <= 1.15

        if ((stepDist <= 0.36 && abs(pos.y - step.destFootY) <= 1.25) || standingOnDest) {
            session.stepIndex++
            session.resetProgress(pos)
            val nextStep = session.currentStep()
            val nextIsFlatBridge = nextStep != null &&
                nextStep.type == VoxelPathfinder.StepType.BRIDGE &&
                nextStep.destFootY == nextStep.anchorFootY
            if (!nextIsFlatBridge) {
                DummyNpcWorldHelper.setCrouching(ref, accessor, false)
            }
            desiredSteering.clearTranslation()
            return true
        }

        desiredSteering.setTranslation(moveX * sneakSpeed, 0.0, moveZ * sneakSpeed)
        return true
    }

    private fun steerBreak(
        ref: Ref<EntityStore>,
        pos: Vector3d,
        step: VoxelPathfinder.PathStep,
        currentYaw: Float,
        chunkStore: ChunkStore,
        session: VoxelPathfinder.SmartPathSession,
        desiredSteering: Steering,
        accessor: ComponentAccessor<EntityStore>
    ): Boolean {
        DummyNpcWorldHelper.setCrouching(ref, accessor, false)

        val b1 = step.auxBlock
        val b2 = step.auxBlock2
        val b1Remaining = b1 != null && !DummyNpcWorldHelper.isPassableAt(chunkStore, b1.x, b1.y, b1.z)
        val b2Remaining = b2 != null && !DummyNpcWorldHelper.isPassableAt(chunkStore, b2.x, b2.y, b2.z)

        if (!b1Remaining && !b2Remaining) {
            val dx = (step.destX + 0.5) - pos.x
            val dz = (step.destZ + 0.5) - pos.z
            val dist = hypot(dx, dz)
            if (dist <= 0.36 && abs(pos.y - step.destFootY) <= 1.25) {
                session.stepIndex++
                session.resetProgress(pos)
                desiredSteering.clearTranslation()
                return true
            }
            if (dist > 1e-4) {
                val ux = dx / dist
                val uz = dz / dist
                desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(ux, uz, currentYaw))
                desiredSteering.setTranslation(ux * walkSpeed, 0.0, uz * walkSpeed)
            }
            return true
        }

        val focus = (if (b1Remaining) b1 else b2) ?: return true
        val bdx = (focus.x + 0.5) - pos.x
        val bdz = (focus.z + 0.5) - pos.z
        val bDist = hypot(bdx, bdz)

        if (bDist > 1e-4) {
            desiredSteering.setYaw(NPCPhysicsMath.headingFromDirection(bdx, bdz, currentYaw))
        }
        if (bDist > 2.2) {
            desiredSteering.setTranslation((bdx / bDist) * walkSpeed, 0.0, (bdz / bDist) * walkSpeed)
        } else {
            desiredSteering.clearTranslation()
        }
        return true
    }
}
