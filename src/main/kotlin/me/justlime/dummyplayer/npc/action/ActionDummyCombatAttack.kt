package me.justlime.dummyplayer.npc.action

import com.google.gson.JsonElement
import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.protocol.InteractionType
import com.hypixel.hytale.server.core.entity.InteractionContext
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent
import com.hypixel.hytale.server.core.modules.interaction.InteractionModule
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.RootInteraction
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.npc.asset.builder.BuilderDescriptorState
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport
import com.hypixel.hytale.server.npc.asset.builder.InstructionType
import com.hypixel.hytale.server.npc.asset.builder.holder.BooleanHolder
import com.hypixel.hytale.server.npc.asset.builder.holder.DoubleHolder
import com.hypixel.hytale.server.npc.asset.builder.holder.StringHolder
import com.hypixel.hytale.server.npc.asset.builder.validators.DoubleRangeValidator
import com.hypixel.hytale.server.npc.asset.builder.validators.DoubleSingleValidator
import com.hypixel.hytale.server.npc.corecomponents.ActionBase
import com.hypixel.hytale.server.npc.corecomponents.builders.BuilderActionBase
import com.hypixel.hytale.server.npc.instructions.Action
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport
import com.hypixel.hytale.server.npc.interactions.NPCInteractionSimulationHandler
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider
import com.hypixel.hytale.server.npc.util.AimingData
import com.hypixel.hytale.server.npc.util.NPCPhysicsMath
import me.justlime.dummyplayer.npc.DummyNpcWorldHelper
import org.joml.Vector3d
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

class BuilderActionDummyCombatAttack : BuilderActionBase() {
    private val attackPause = DoubleHolder()
    private val meleeConeAngle = DoubleHolder()
    private val damageFriendlies = BooleanHolder()
    private val fallbackAttack = StringHolder()

    override fun getShortDescription(): String =
        "Equips the dummy's best weapon from inventory and attacks using the weapon's primary interaction (or melee fallback)"

    override fun getLongDescription(): String = shortDescription

    override fun build(builderSupport: BuilderSupport): Action = ActionDummyCombatAttack(this, builderSupport)

    override fun getBuilderDescriptorState(): BuilderDescriptorState = BuilderDescriptorState.Stable

    override fun readConfig(data: JsonElement): BuilderActionDummyCombatAttack {
        getDouble(
            data,
            "AttackPause",
            attackPause,
            0.45,
            DoubleSingleValidator.greaterEqual0(),
            BuilderDescriptorState.Stable,
            "Minimum pause seconds between melee swings",
            null
        )
        getDouble(
            data,
            "MeleeConeAngle",
            meleeConeAngle,
            65.0,
            DoubleRangeValidator.fromExclToIncl(0.0, 360.0),
            BuilderDescriptorState.Stable,
            "Horizontal cone angle in degrees required before swinging",
            null
        )
        getBoolean(
            data,
            "DamageFriendlies",
            damageFriendlies,
            true,
            BuilderDescriptorState.Stable,
            "Bypass ignored damage groups when hitting target",
            null
        )
        getString(
            data,
            "FallbackAttack",
            fallbackAttack,
            "Root_NPC_Attack_Melee",
            null,
            BuilderDescriptorState.Stable,
            "RootInteraction fallback used when unarmed or holding a non-weapon",
            null
        )
        requireInstructionType(InstructionType.NPCOnlyInstructions)
        requireNotInForEach()
        return this
    }

    fun getAttackPause(support: BuilderSupport): Double = attackPause.get(support.executionContext)

    fun getMeleeConeAngle(support: BuilderSupport): Double = meleeConeAngle.get(support.executionContext)

    fun isDamageFriendlies(support: BuilderSupport): Boolean = damageFriendlies.get(support.executionContext)

    fun getFallbackAttack(support: BuilderSupport): String = fallbackAttack.get(support.executionContext)
}

class ActionDummyCombatAttack(
    builder: BuilderActionDummyCombatAttack,
    support: BuilderSupport
) : ActionBase(builder) {
    private val id = support.nextAttackIndex
    private val attackPause = builder.getAttackPause(support)
    private val meleeConeHalfRad = Math.toRadians(builder.getMeleeConeAngle(support) * 0.5)
    private val damageFriendlies = builder.isDamageFriendlies(support)
    private val fallbackAttack = builder.getFallbackAttack(support)
    private val targetVec = Vector3d()
    private var localCooldown = 0.0

    override fun activate(executionSupport: ExecutionSupport, sensorInfo: InfoProvider?) {
        super.activate(executionSupport, sensorInfo)
        sensorInfo?.getPassedExtraInfo(AimingData::class.java)?.tryClaim(id)
    }

    override fun deactivate(executionSupport: ExecutionSupport, sensorInfo: InfoProvider?) {
        super.deactivate(executionSupport, sensorInfo)
        sensorInfo?.getPassedExtraInfo(AimingData::class.java)?.release()
    }

    override fun canExecute(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        sensorInfo: InfoProvider?,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        localCooldown = (localCooldown - dt).coerceAtLeast(0.0)
        if (!super.canExecute(ref, executionSupport, sensorInfo, dt, store)) return false
        if (localCooldown > 0.0) return false
        return !executionSupport.combatSupport.isExecutingAttack
    }

    override fun execute(
        ref: Ref<EntityStore>,
        executionSupport: ExecutionSupport,
        sensorInfo: InfoProvider?,
        dt: Double,
        store: Store<EntityStore>
    ): Boolean {
        super.execute(ref, executionSupport, sensorInfo, dt, store)

        val equipped = DummyNpcWorldHelper.equipBestWeaponForCombat(ref, store)

        val interactionManager = store.getComponent(ref, InteractionModule.get().interactionManagerComponent)
            ?: return true
        val transform = store.getComponent(ref, TransformComponent.getComponentType()) ?: return true
        val headRotation = store.getComponent(ref, HeadRotation.getComponentType())

        val aimingData = sensorInfo?.getPassedExtraInfo(AimingData::class.java)
            ?.takeIf { it.isClaimedBy(id) }
        aimingData?.requireCloseCombat()

        val posProvider = sensorInfo?.positionProvider
        if (posProvider != null && sensorInfo.hasPosition() && posProvider.providePosition(targetVec)) {
            val pos = transform.position
            val dx = targetVec.x - pos.x
            val dy = targetVec.y - pos.y
            val dz = targetVec.z - pos.z
            val horiz = hypot(dx, dz)
            if (horiz > 3.6 || abs(dy) > 2.6) {
                return true
            }
            if (horiz > 1e-4) {
                val desiredYaw = NPCPhysicsMath.headingFromDirection(dx, dz, transform.rotation.yaw())
                val currentYaw = headRotation?.rotation?.yaw() ?: transform.rotation.yaw()
                val yawError = abs(NPCPhysicsMath.turnAngle(currentYaw, desiredYaw))
                if (yawError > meleeConeHalfRad) {
                    // Snap head orientation toward target so selector hits cleanly without getting stuck
                    headRotation?.rotation?.setYaw(desiredYaw)
                    headRotation?.rotation?.setPitch(atan2(dy, horiz).toFloat().coerceIn(-1.1f, 1.1f))
                }
            }
        }

        // Prevent Charging interactions (like Weapon_Sword_Primary) from hanging in charge state
        val simHandler = interactionManager.interactionSimulationHandler
        if (simHandler is NPCInteractionSimulationHandler) {
            simHandler.requestChargeTime(0.0f)
        }

        val context = InteractionContext.forInteraction(interactionManager, ref, InteractionType.Primary, store)
        val itemPrimaryRoot = if (equipped != null && equipped.item.weapon != null) {
            context.getRootInteractionId(InteractionType.Primary)
        } else {
            null
        }
        val interactionId = itemPrimaryRoot ?: fallbackAttack
        val rootAsset = RootInteraction.getAssetMap().getAsset(interactionId)
            ?: RootInteraction.getAssetMap().getAsset(fallbackAttack)
            ?: return true

        val chain = interactionManager.initChain(InteractionType.Primary, context, rootAsset, false)
        interactionManager.queueExecuteChain(chain)
        executionSupport.combatSupport.setExecutingAttack(chain, damageFriendlies, attackPause)
        aimingData?.setHaveAttacked(true)
        localCooldown = attackPause
        return true
    }
}
