package me.justlime.dummyplayer.listener

import com.hypixel.hytale.protocol.InteractionType
import com.hypixel.hytale.protocol.Packet
import com.hypixel.hytale.protocol.packets.interaction.SyncInteractionChains
import com.hypixel.hytale.server.core.io.PacketHandler
import com.hypixel.hytale.server.core.io.adapter.PacketWatcher

class PacketListener : PacketWatcher {
    override fun accept(packetHandler: PacketHandler, packet: Packet) {
        if (packet.id != 290) {
            return
        }
        val interactionChains = packet as SyncInteractionChains
        val updates = interactionChains.updates

        for (item in updates) {
            val playerAuthentication = packetHandler.getAuth()
            val uuid: String? = playerAuthentication?.uuid?.toString()
            val interactionType = item.interactionType
            if (interactionType == InteractionType.Use) {
                // code here
            }
        }
    }
}