package me.justlime.dummyplayer.network

import com.hypixel.hytale.protocol.ToClientPacket
import com.hypixel.hytale.protocol.io.ChannelConnection
import com.hypixel.hytale.protocol.packets.connection.Ping
import com.hypixel.hytale.protocol.packets.connection.Pong
import com.hypixel.hytale.protocol.packets.connection.PongType
import com.hypixel.hytale.protocol.packets.interface_.ServerMessage
import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.auth.PlayerAuthentication
import com.hypixel.hytale.server.core.io.ProtocolVersion
import com.hypixel.hytale.server.core.io.handlers.game.GamePacketHandler
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource
import me.justlime.dummyplayer.listener.DummyChatListener
import me.justlime.dummyplayer.service.DummyUIProxyService
import java.time.Instant
import java.util.concurrent.CompletableFuture


class DummyPacketHandler(
    channelConnection: ChannelConnection,
    protocolVersion: ProtocolVersion,
    authentication: PlayerAuthentication,
    val simulatedPingMs: Long,
) : GamePacketHandler(channelConnection, protocolVersion, authentication) {
    override fun getIdentifier(): String {
        return "DummyConnection"
    }

    override fun write(packet: ToClientPacket) {
        if (packet is ServerMessage) {
            val dummyName = this.auth?.username ?: return
            val formattedMessage = packet.message ?: return
            val message = Message(formattedMessage)
            DummyChatListener.onPacketSend(dummyName, message)
            return
        }

        if (DummyUIProxyService.handleDummyOutbound(this.playerRef, packet)) {
            return
        }

        if (packet is Ping) {
            val instantData = WorldTimeResource.instantToInstantData(Instant.now())
            handlePong(Pong(packet.id, instantData, PongType.Raw, 0.toShort()))
            handlePong(Pong(packet.id, instantData, PongType.Direct, 0.toShort()))

            if (simulatedPingMs > 0) {
//                TODO
//                scheduler.schedule({
//                    val tickInstantData = WorldTimeResource.instantToInstantData(Instant.now())
//                    handlePong(Pong(packet.id, tickInstantData, PongType.Tick, 0.toShort()))
//                }, simulatedPingMs, TimeUnit.MILLISECONDS)
            } else {
                handlePong(Pong(packet.id, instantData, PongType.Tick, 0.toShort()))
            }
            return
        }
    }

    override fun write(vararg packets: ToClientPacket) {
        for (p in packets) {
            write(p)
        }
    }

    override fun writeNoCache(packet: ToClientPacket) {
        write(packet)
    }

    override fun writePacket(packet: ToClientPacket, cache: Boolean): Boolean {
        write(packet)
        return true
    }

    override fun setClientReadyForChunksFuture(future: CompletableFuture<Void>) {
        future.complete(null)
    }
}