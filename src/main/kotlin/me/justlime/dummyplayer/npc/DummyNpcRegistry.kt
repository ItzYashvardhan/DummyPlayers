package me.justlime.dummyplayer.npc

import com.hypixel.hytale.server.npc.NPCPlugin
import me.justlime.dummyplayer.npc.action.BuilderActionBridgeStep
import me.justlime.dummyplayer.npc.action.BuilderActionDummyCombatAttack
import me.justlime.dummyplayer.npc.action.BuilderActionLootChestBlocks
import me.justlime.dummyplayer.npc.action.BuilderActionPlayerDestroyBlock
import me.justlime.dummyplayer.npc.action.BuilderActionPlayerPlaceBlock
import me.justlime.dummyplayer.npc.action.BuilderActionSmartPathExecute
import me.justlime.dummyplayer.npc.motion.BuilderBodyMotionBridge
import me.justlime.dummyplayer.npc.motion.BuilderBodyMotionSmartPath
import me.justlime.dummyplayer.npc.motion.BuilderHeadMotionBridgeLook
import me.justlime.dummyplayer.npc.motion.BuilderHeadMotionSmartPathLook
import me.justlime.dummyplayer.npc.sensor.BuilderSensorFindHuntTarget
import me.justlime.dummyplayer.npc.sensor.BuilderSensorFindIsland
import me.justlime.dummyplayer.npc.sensor.BuilderSensorFindLootableChest
import me.justlime.dummyplayer.npc.sensor.BuilderSensorFindObstacle
import me.justlime.dummyplayer.npc.sensor.BuilderSensorHasPlaceableBlock
import me.justlime.dummyplayer.npc.sensor.BuilderSensorNeedsBlocks

/**
 * Registers custom NPC sensors, actions, and body motions used by DummyPlayers bot roles.
 */
object DummyNpcRegistry {
    fun register() {
        NPCPlugin.get()
            .registerCoreComponentType("DummyHasPlaceableBlock", ::BuilderSensorHasPlaceableBlock)
            .registerCoreComponentType("DummyFindLootableChest", ::BuilderSensorFindLootableChest)
            .registerCoreComponentType("DummyFindIsland", ::BuilderSensorFindIsland)
            .registerCoreComponentType("DummyFindObstacle", ::BuilderSensorFindObstacle)
            .registerCoreComponentType("DummyFindHuntTarget", ::BuilderSensorFindHuntTarget)
            .registerCoreComponentType("DummyNeedsBlocks", ::BuilderSensorNeedsBlocks)
            .registerCoreComponentType("DummyLootChestBlocks", ::BuilderActionLootChestBlocks)
            .registerCoreComponentType("DummyBridgeStep", ::BuilderActionBridgeStep)
            .registerCoreComponentType("DummyPlayerPlaceBlock", ::BuilderActionPlayerPlaceBlock)
            .registerCoreComponentType("DummyPlayerDestroyBlock", ::BuilderActionPlayerDestroyBlock)
            .registerCoreComponentType("DummySmartPathExecute", ::BuilderActionSmartPathExecute)
            .registerCoreComponentType("DummyCombatAttack", ::BuilderActionDummyCombatAttack)
            .registerCoreComponentType("DummyBridge", ::BuilderBodyMotionBridge)
            .registerCoreComponentType("DummyBridgeLook", ::BuilderHeadMotionBridgeLook)
            .registerCoreComponentType("DummySmartPath", ::BuilderBodyMotionSmartPath)
            .registerCoreComponentType("DummySmartPathLook", ::BuilderHeadMotionSmartPathLook)
    }
}
