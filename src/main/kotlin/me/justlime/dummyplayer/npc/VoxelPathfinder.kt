package me.justlime.dummyplayer.npc

import com.hypixel.hytale.component.ComponentAccessor
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.math.util.MathUtil
import com.hypixel.hytale.server.core.entity.UUIDComponent
import com.hypixel.hytale.server.core.universe.world.World
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import org.joml.Vector3d
import org.joml.Vector3i
import java.util.ArrayList
import java.util.HashMap
import java.util.PriorityQueue
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Weighted 3D voxel pathfinder simulating a real player's movement decisions:
 *  - Always chooses existing walkable paths first (`WALK` cost ~1.0)
 *  - Uses parkour gap jumps (`JUMP` cost ~2.1–2.8) with configurable chance instead of placing blocks
 *  - Sneak-bridges across wider gaps (`BRIDGE` cost ~5.5) only when carrying placeable blocks
 *  - Breaks obstructing non-container solid blocks (`BREAK` cost ~7.0 per block) only when detours are longer
 */
object VoxelPathfinder {

    enum class StepType {
        WALK,
        JUMP,
        MANTLE,
        BRIDGE,
        BREAK
    }

    data class PathStep(
        val type: StepType,
        val destX: Int,
        val destFootY: Int,
        val destZ: Int,
        val anchorX: Int,
        val anchorFootY: Int,
        val anchorZ: Int,
        val auxBlock: Vector3i? = null,
        val auxBlock2: Vector3i? = null
    )

    data class PlanResult(
        val steps: List<PathStep>,
        val reachedGoal: Boolean,
        val bestEndDistSq: Double = Double.MAX_VALUE
    )

    class SmartPathSession(
        var targetRef: Ref<EntityStore>? = null,
        val targetPos: Vector3d = Vector3d(),
        var steps: List<PathStep> = emptyList(),
        var stepIndex: Int = 0,
        var replanCooldown: Double = 0.0,
        var jumpLaunched: Boolean = false,
        var jumpElapsed: Double = 0.0,
        var mantleCompletedClimb: Boolean = false,
        var breakCooldown: Double = 0.0,
        var bridgeCooldown: Double = 0.0,
        var stuckTimer: Double = 0.0,
        val lastProgressPos: Vector3d = Vector3d(),
        var useNativeSeek: Boolean = true,
        var nativeStallTimer: Double = 0.0,
        val lastNativePos: Vector3d = Vector3d(),
        var weaponEquipCooldown: Double = 0.0,
        var needsBlocksForPath: Boolean = false,
        var isLootingBlocks: Boolean = false,
        val gapJumpDecisions: HashMap<Long, Boolean> = HashMap()
    ) {
        fun currentStep(): PathStep? = steps.getOrNull(stepIndex)

        fun resetProgress(pos: Vector3d) {
            jumpLaunched = false
            jumpElapsed = 0.0
            mantleCompletedClimb = false
            stuckTimer = 0.0
            lastProgressPos.set(pos)
        }

        fun invalidatePath() {
            steps = emptyList()
            stepIndex = 0
            jumpLaunched = false
            jumpElapsed = 0.0
            mantleCompletedClimb = false
            stuckTimer = 0.0
        }
    }

    private val smartSessions = ConcurrentHashMap<UUID, SmartPathSession>()

    fun getOrCreateSession(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>): SmartPathSession? {
        val uuid = accessor.getComponent(ref, UUIDComponent.getComponentType())?.uuid ?: return null
        return smartSessions.computeIfAbsent(uuid) { SmartPathSession() }
    }

    fun getSession(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>): SmartPathSession? {
        val uuid = accessor.getComponent(ref, UUIDComponent.getComponentType())?.uuid ?: return null
        return smartSessions[uuid]
    }

    fun clearSession(ref: Ref<EntityStore>, accessor: ComponentAccessor<EntityStore>) {
        val uuid = accessor.getComponent(ref, UUIDComponent.getComponentType())?.uuid ?: return
        smartSessions[uuid]?.invalidatePath()
        DummyNpcWorldHelper.setCrouching(ref, accessor, false)
    }

    private class AStarNode(
        val key: Long,
        val x: Int,
        val y: Int,
        val z: Int,
        var g: Double,
        var f: Double,
        var parentKey: Long,
        var stepFromParent: PathStep?
    ) : Comparable<AStarNode> {
        override fun compareTo(other: AStarNode): Int = f.compareTo(other.f)
    }

    // 24 bits X (signed offset), 16 bits Y, 24 bits Z (signed offset)
    private fun packPos(x: Int, y: Int, z: Int): Long {
        return ((x.toLong() and 0xFFFFFFL) shl 40) or
            ((y.toLong() and 0xFFFFL) shl 24) or
            (z.toLong() and 0xFFFFFFL)
    }

    private fun heuristic(x: Int, y: Int, z: Int, gx: Int, gy: Int, gz: Int): Double {
        val dx = abs(gx - x).toDouble()
        val dy = abs(gy - y).toDouble()
        val dz = abs(gz - z).toDouble()
        val diag = min(dx, dz)
        val straight = max(dx, dz) - diag
        return (diag * 1.414 + straight + dy * 1.65) * 1.05
    }

    private val CARDINAL_DIRS = intArrayOf(1, 0, -1, 0, 0, 1, 0, -1)
    private val DIAGONAL_DIRS = intArrayOf(1, 1, 1, -1, -1, 1, -1, -1)

    fun findPath(
        world: World,
        startPos: Vector3d,
        goalPos: Vector3d,
        allowBridge: Boolean,
        allowBreak: Boolean,
        jumpChance: Double,
        gapJumpCache: MutableMap<Long, Boolean>,
        maxExpansions: Int = 10000,
        goalStopDistance: Double = 2.2,
        breakerRef: Ref<EntityStore>? = null,
        accessor: ComponentAccessor<EntityStore>? = null
    ): PlanResult {
        val chunkStore = world.chunkStore

        val startX = MathUtil.floor(startPos.x)
        val rawStartFootY = MathUtil.floor(startPos.y + 0.08)
        val startZ = MathUtil.floor(startPos.z)
        val startGroundY = DummyNpcWorldHelper.findStandableNear(chunkStore, startX, startZ, rawStartFootY - 1, -2, 1)
            ?: (rawStartFootY - 1)
        val startFootY = startGroundY + 1

        val goalX = MathUtil.floor(goalPos.x)
        val rawGoalFootY = MathUtil.floor(goalPos.y + 0.08)
        val goalZ = MathUtil.floor(goalPos.z)
        val goalGroundY = DummyNpcWorldHelper.findStandableNear(chunkStore, goalX, goalZ, rawGoalFootY - 1, -3, 2)
        val goalFootY = (goalGroundY ?: (rawGoalFootY - 1)) + 1

        val startKey = packPos(startX, startFootY, startZ)
        val openSet = PriorityQueue<AStarNode>(256)
        val nodes = HashMap<Long, AStarNode>(1024)
        val closed = HashSet<Long>(1024)

        val startH = heuristic(startX, startFootY, startZ, goalX, goalFootY, goalZ)
        val startNode = AStarNode(startKey, startX, startFootY, startZ, 0.0, startH, 0L, null)
        nodes[startKey] = startNode
        openSet.add(startNode)

        var bestNode = startNode
        var bestH = startH
        val stopDistSq = goalStopDistance * goalStopDistance
        val maxSearchHorizDist = max(48, (hypot((goalX - startX).toDouble(), (goalZ - startZ).toDouble()) + 28).toInt())

        var expansions = 0
        while (openSet.isNotEmpty() && expansions < maxExpansions) {
            val current = openSet.poll()
            if (!closed.add(current.key)) continue

            val ddx = (current.x - goalX).toDouble()
            val ddy = (current.y - goalFootY).toDouble()
            val ddz = (current.z - goalZ).toDouble()
            if (ddx * ddx + ddz * ddz <= stopDistSq && abs(ddy) <= 2.2) {
                return PlanResult(reconstructSteps(nodes, current), reachedGoal = true, bestEndDistSq = ddx * ddx + ddy * ddy + ddz * ddz)
            }

            val curH = heuristic(current.x, current.y, current.z, goalX, goalFootY, goalZ)
            if (curH < bestH - 0.15) {
                bestH = curH
                bestNode = current
            }

            expansions++

            // 1. Cardinal WALK / BRIDGE / BREAK transitions
            var d = 0
            while (d < CARDINAL_DIRS.size) {
                val dx = CARDINAL_DIRS[d]
                val dz = CARDINAL_DIRS[d + 1]
                d += 2
                val nx = current.x + dx
                val nz = current.z + dz
                if (abs(nx - startX) > maxSearchHorizDist || abs(nz - startZ) > maxSearchHorizDist) continue

                val groundAtNeighbor = DummyNpcWorldHelper.findStandableNear(chunkStore, nx, nz, current.y - 1, -3, 1)
                if (groundAtNeighbor != null) {
                    val destFootY = groundAtNeighbor + 1
                    val canMoveVertically = if (destFootY > current.y) {
                        DummyNpcWorldHelper.isPassableAt(chunkStore, current.x, current.y + 2, current.z)
                    } else {
                        // Drop clearance along the landing column above destFootY + 1 up to current.y + 1
                        hasDropClearance(chunkStore, nx, destFootY + 2, current.y + 1, nz)
                    }
                    if (canMoveVertically) {
                        val stepCost = when {
                            destFootY > current.y -> 1.35
                            destFootY < current.y -> 1.1 + 0.18 * (current.y - destFootY)
                            else -> 1.0
                        }
                        relaxNeighbor(
                            openSet, nodes, closed, current,
                            nx, destFootY, nz,
                            current.g + stepCost,
                            goalX, goalFootY, goalZ,
                            PathStep(StepType.WALK, nx, destFootY, nz, current.x, current.y, current.z)
                        )
                        // Only skip jump/bridge checks when ground is level or +1 step up;
                        // if ground drops below current.y - 1, still evaluate parkour gap jumps and bridges!
                        if (destFootY >= current.y) {
                            continue
                        }
                    }
                }

                // 1b. Hand Mantle / Climb Up +2, +3, +4 block ledges (Hytale player ledge mantle!)
                // Strictly cheaper than mining through walls so going above/over walls is preferred when efficient
                for (dy in 2..4) {
                    val destFootY = current.y + dy
                    if (!DummyNpcWorldHelper.isStandable(chunkStore, nx, destFootY - 1, nz)) continue
                    if (hasDropClearance(chunkStore, current.x, current.y + 2, destFootY + 1, current.z)) {
                        val mantleCost = 2.5 + (dy - 1) * 0.9
                        relaxNeighbor(
                            openSet, nodes, closed, current,
                            nx, destFootY, nz,
                            current.g + mantleCost,
                            goalX, goalFootY, goalZ,
                            PathStep(StepType.MANTLE, nx, destFootY, nz, current.x, current.y, current.z)
                        )
                    }
                }

                // 2. Parkour JUMP & BRIDGE over any gap/drop where (nx, current.y - 1, nz) is passable
                val gapAtFoot = DummyNpcWorldHelper.isPassableAt(chunkStore, nx, current.y - 1, nz)
                if (gapAtFoot) {
                    // Check parkour JUMP over gap BEFORE bridging/dropping (cheaper cost when JumpChance hits!)
                    if (jumpChance > 0.0) {
                        val gapDecision = gapJumpCache.getOrPut(packPos(nx, current.y, nz)) {
                            Random.nextDouble() < jumpChance
                        }
                        if (gapDecision) {
                            tryEnqueueParkourJumps(
                                chunkStore, openSet, nodes, closed, current,
                                dx, dz, goalX, goalFootY, goalZ
                            )
                        }
                    }

                    // Flat sneak-bridge: place support at (nx, current.y - 1, nz)
                    if (allowBridge &&
                        DummyNpcWorldHelper.isPassableAt(chunkStore, nx, current.y, nz) &&
                        DummyNpcWorldHelper.isPassableAt(chunkStore, nx, current.y + 1, nz)
                    ) {
                        relaxNeighbor(
                            openSet, nodes, closed, current,
                            nx, current.y, nz,
                            current.g + 5.5,
                            goalX, goalFootY, goalZ,
                            PathStep(
                                StepType.BRIDGE,
                                nx, current.y, nz,
                                current.x, current.y, current.z,
                                auxBlock = Vector3i(nx, current.y - 1, nz)
                            )
                        )
                    }
                }

                // 2b. Staircase BRIDGE up (+1 Y) even alongside walls/cliffs when climbing toward higher targets
                if (allowBridge &&
                    current.y < goalFootY + 2 &&
                    DummyNpcWorldHelper.isPassableAt(chunkStore, nx, current.y, nz) &&
                    DummyNpcWorldHelper.isPassableAt(chunkStore, nx, current.y + 1, nz) &&
                    DummyNpcWorldHelper.isPassableAt(chunkStore, nx, current.y + 2, nz) &&
                    DummyNpcWorldHelper.isPassableAt(chunkStore, current.x, current.y + 2, current.z)
                ) {
                    val climbCost = if (current.y < goalFootY) 3.4 else 6.0
                    relaxNeighbor(
                        openSet, nodes, closed, current,
                        nx, current.y + 1, nz,
                        current.g + climbCost,
                        goalX, goalFootY, goalZ,
                        PathStep(
                            StepType.BRIDGE,
                            nx, current.y + 1, nz,
                            current.x, current.y, current.z,
                            auxBlock = Vector3i(nx, current.y, nz)
                        )
                    )
                }

                // 3. BREAK obstructing solid blocks at (nx, current.y..current.y+1, nz)
                // Expensive (9.5/block) so walking around, mantling 2-4 blocks up, or climbing over is preferred first
                if (allowBreak && DummyNpcWorldHelper.isSolidAt(chunkStore, nx, current.y - 1, nz)) {
                    val footSolid = !DummyNpcWorldHelper.isPassableAt(chunkStore, nx, current.y, nz)
                    val headSolid = !DummyNpcWorldHelper.isPassableAt(chunkStore, nx, current.y + 1, nz)
                    if (footSolid || headSolid) {
                        val b1 = if (footSolid) Vector3i(nx, current.y, nz) else null
                        val b2 = if (headSolid) Vector3i(nx, current.y + 1, nz) else null
                        val ok1 = b1 == null || DummyNpcWorldHelper.isBreakableObstacle(world, chunkStore, b1.x, b1.y, b1.z, breakerRef, accessor)
                        val ok2 = b2 == null || DummyNpcWorldHelper.isBreakableObstacle(world, chunkStore, b2.x, b2.y, b2.z, breakerRef, accessor)
                        if (ok1 && ok2) {
                            val blockCount = (if (b1 != null) 1 else 0) + (if (b2 != null) 1 else 0)
                            val primary = b2 ?: b1
                            val secondary = if (b2 != null) b1 else null
                            relaxNeighbor(
                                openSet, nodes, closed, current,
                                nx, current.y, nz,
                                current.g + 1.2 + blockCount * 9.5,
                                goalX, goalFootY, goalZ,
                                PathStep(
                                    StepType.BREAK,
                                    nx, current.y, nz,
                                    current.x, current.y, current.z,
                                    auxBlock = primary,
                                    auxBlock2 = secondary
                                )
                            )
                        }
                    }
                }
            }

            // 4. Diagonal flat WALK (only when both corner wings are passable and flat)
            var diag = 0
            while (diag < DIAGONAL_DIRS.size) {
                val dx = DIAGONAL_DIRS[diag]
                val dz = DIAGONAL_DIRS[diag + 1]
                diag += 2
                val nx = current.x + dx
                val nz = current.z + dz
                if (abs(nx - startX) > maxSearchHorizDist || abs(nz - startZ) > maxSearchHorizDist) continue

                if (DummyNpcWorldHelper.isStandable(chunkStore, nx, current.y - 1, nz) &&
                    DummyNpcWorldHelper.isPassableAt(chunkStore, current.x + dx, current.y, current.z) &&
                    DummyNpcWorldHelper.isPassableAt(chunkStore, current.x + dx, current.y + 1, current.z) &&
                    DummyNpcWorldHelper.isPassableAt(chunkStore, current.x, current.y, current.z + dz) &&
                    DummyNpcWorldHelper.isPassableAt(chunkStore, current.x, current.y + 1, current.z + dz)
                ) {
                    relaxNeighbor(
                        openSet, nodes, closed, current,
                        nx, current.y, nz,
                        current.g + 1.414,
                        goalX, goalFootY, goalZ,
                        PathStep(StepType.WALK, nx, current.y, nz, current.x, current.y, current.z)
                    )
                }
            }

            // 5. Pillar straight up (+1 Y) when goal is significantly above or boxed in
            if (allowBridge &&
                current.y < goalFootY &&
                DummyNpcWorldHelper.isPassableAt(chunkStore, current.x, current.y + 2, current.z) &&
                DummyNpcWorldHelper.isPassableAt(chunkStore, current.x, current.y + 3, current.z) &&
                DummyNpcWorldHelper.isPassableAt(chunkStore, current.x, current.y, current.z)
            ) {
                relaxNeighbor(
                    openSet, nodes, closed, current,
                    current.x, current.y + 1, current.z,
                    current.g + 5.2,
                    goalX, goalFootY, goalZ,
                    PathStep(
                        StepType.BRIDGE,
                        current.x, current.y + 1, current.z,
                        current.x, current.y, current.z,
                        auxBlock = Vector3i(current.x, current.y, current.z)
                    )
                )
            }
        }

        val steps = reconstructSteps(nodes, bestNode)
        val bdx = (bestNode.x - goalX).toDouble()
        val bdy = (bestNode.y - goalFootY).toDouble()
        val bdz = (bestNode.z - goalZ).toDouble()
        return PlanResult(steps, reachedGoal = false, bestEndDistSq = bdx * bdx + bdy * bdy + bdz * bdz)
    }

    private fun tryEnqueueParkourJumps(
        chunkStore: ChunkStore,
        openSet: PriorityQueue<AStarNode>,
        nodes: HashMap<Long, AStarNode>,
        closed: HashSet<Long>,
        current: AStarNode,
        dx: Int,
        dz: Int,
        goalX: Int,
        goalFootY: Int,
        goalZ: Int
    ) {
        // Player jump arc peaks ~1.25 blocks above takeoff with 1.85 hitbox height -> must have y+2 AND y+3 clear!
        if (!DummyNpcWorldHelper.isPassableAt(chunkStore, current.x, current.y + 2, current.z) ||
            !DummyNpcWorldHelper.isPassableAt(chunkStore, current.x, current.y + 3, current.z)
        ) {
            return
        }

        // Try 2-block, 3-block, and 4-block gap jumps
        for (dist in 2..4) {
            val tx = current.x + dx * dist
            val tz = current.z + dz * dist

            // Verify full jump-arc headroom (y..y+3) across intermediate gap cells so no overhead block bonks head
            var corridorClear = true
            for (mid in 1 until dist) {
                val mx = current.x + dx * mid
                val mz = current.z + dz * mid
                if (!DummyNpcWorldHelper.isPassableAt(chunkStore, mx, current.y, mz) ||
                    !DummyNpcWorldHelper.isPassableAt(chunkStore, mx, current.y + 1, mz) ||
                    !DummyNpcWorldHelper.isPassableAt(chunkStore, mx, current.y + 2, mz) ||
                    !DummyNpcWorldHelper.isPassableAt(chunkStore, mx, current.y + 3, mz)
                ) {
                    corridorClear = false
                    break
                }
            }
            if (!corridorClear) break

            val maxDy = if (dist == 2) 1 else 0
            val minDy = -2
            val landingGround = DummyNpcWorldHelper.findStandableNear(chunkStore, tx, tz, current.y - 1, minDy, maxDy)
                ?: continue
            val landingFootY = landingGround + 1
            // Require clear landing headspace up to arc peak as well
            val requiredTopClearY = max(current.y + 3, landingFootY + 2)
            if (!hasDropClearance(chunkStore, tx, landingFootY + 2, requiredTopClearY, tz)) continue

            val jumpCost = 1.9 + dist * 0.35 + if (landingFootY > current.y) 0.5 else 0.0
            relaxNeighbor(
                openSet, nodes, closed, current,
                tx, landingFootY, tz,
                current.g + jumpCost,
                goalX, goalFootY, goalZ,
                PathStep(StepType.JUMP, tx, landingFootY, tz, current.x, current.y, current.z)
            )
        }
    }

    private fun hasDropClearance(chunkStore: ChunkStore, x: Int, minY: Int, maxY: Int, z: Int): Boolean {
        for (y in minY..maxY) {
            if (!DummyNpcWorldHelper.isPassableAt(chunkStore, x, y, z)) return false
        }
        return true
    }

    private fun relaxNeighbor(
        openSet: PriorityQueue<AStarNode>,
        nodes: HashMap<Long, AStarNode>,
        closed: HashSet<Long>,
        current: AStarNode,
        nx: Int,
        ny: Int,
        nz: Int,
        tentativeG: Double,
        goalX: Int,
        goalFootY: Int,
        goalZ: Int,
        step: PathStep
    ) {
        val nKey = packPos(nx, ny, nz)
        if (closed.contains(nKey)) return
        val existing = nodes[nKey]
        if (existing == null) {
            val f = tentativeG + heuristic(nx, ny, nz, goalX, goalFootY, goalZ)
            val created = AStarNode(nKey, nx, ny, nz, tentativeG, f, current.key, step)
            nodes[nKey] = created
            openSet.add(created)
        } else if (tentativeG < existing.g) {
            existing.g = tentativeG
            existing.f = tentativeG + heuristic(nx, ny, nz, goalX, goalFootY, goalZ)
            existing.parentKey = current.key
            existing.stepFromParent = step
            openSet.add(existing)
        }
    }

    private fun reconstructSteps(nodes: Map<Long, AStarNode>, tail: AStarNode): List<PathStep> {
        val reversed = ArrayList<PathStep>()
        var cursor: AStarNode? = tail
        while (cursor != null) {
            val step = cursor.stepFromParent ?: break
            reversed.add(step)
            cursor = nodes[cursor.parentKey]
        }
        reversed.reverse()
        return reversed
    }
}
