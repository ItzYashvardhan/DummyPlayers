package me.justlime.dummyplayer.channels

import com.hypixel.hytale.protocol.FormattedMessage
import com.hypixel.hytale.protocol.NetworkChannel
import com.hypixel.hytale.protocol.ToClientPacket
import com.hypixel.hytale.protocol.io.ChannelConnection
import com.hypixel.hytale.protocol.io.ConnectionHandler
import com.hypixel.hytale.protocol.io.PacketStatsRecorder
import com.hypixel.hytale.protocol.packets.connection.QuicApplicationErrorCode
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.security.cert.X509Certificate
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.function.BiConsumer
import java.util.function.BooleanSupplier
import java.util.logging.Level

class DummyChannelConnection : ChannelConnection {
    // Fake local address for the dummy
    private val dummyAddress = InetSocketAddress("127.0.0.1", 0)

    // ==========================================
    // Packet Writing (Sinks into the void)
    // ==========================================
    override fun flush() {}
    override fun write(packet: ToClientPacket) {}
    override fun writeAndFlush(packet: ToClientPacket) {}
    override fun write(packets: Array<out ToClientPacket>) {}
    override fun writeAndFlush(packets: Array<out ToClientPacket>) {}

    // ==========================================
    // Connection State
    // ==========================================
    override fun isActive(): Boolean = true
    override fun isWritable(): Boolean = true
    override fun remoteAddress(): SocketAddress = dummyAddress
    override fun formatRemoteAddress(): String = "Dummy[127.0.0.1:0]"
    override fun isFromSameOrigin(connection: ChannelConnection): Boolean = this === connection

    // ==========================================
    // Disconnection & Cleanup
    // ==========================================
    override fun disconnect(message: FormattedMessage) {}
    override fun closeConnection() {}
    override fun closeApplicationConnection() {}
    override fun closeApplicationConnection(code: QuicApplicationErrorCode) {}
    override fun closeApplicationConnection(
        p0: QuicApplicationErrorCode,
        p1: FormattedMessage
    ) {

    }

    // ==========================================
    // Threading & Execution
    // ==========================================
    override fun execute(runnable: Runnable) {
        // Run immediately on the current thread
        runnable.run()
    }

    // ==========================================
    // Timeouts (No-ops for a dummy)
    // ==========================================
    override fun initTimeoutContext(s1: String, s2: String) {}
    override fun updateTimeoutContext(s1: String, s2: String) {}
    override fun updateTimeoutContext(s: String) {}
    override fun setPacketTimeout(duration: Duration) {}
    override fun clearPacketTimeout() {
        TODO("Not yet implemented")
    }

    override fun setStageTimeout(
        s: String,
        duration: Duration,
        booleanSupplier: BooleanSupplier,
        runnable: Runnable
    ) {}
    override fun clearStageTimeout() {}

    // ==========================================
    // Channels & Handlers
    // ==========================================
    override fun setupAuxiliaryChannels(
        handler: ConnectionHandler,
        consumer: BiConsumer<NetworkChannel, ChannelConnection>
    ): CompletableFuture<Void> {
        return CompletableFuture.completedFuture(null)
    }
    
    override fun setChannelHandler(handler: ConnectionHandler) {}
    override fun updateStreamPriority(i: Int, b: Boolean) {}

    // ==========================================
    // Metrics & Security (Null returns)
    // ==========================================
    override fun getPacketStatsRecorder(): PacketStatsRecorder? = null
    override fun getSniHostname(): String? = null
    override fun getClientCertificate(): X509Certificate? = null
    override fun logConnectionTimings(s: String, level: Level) {}
}