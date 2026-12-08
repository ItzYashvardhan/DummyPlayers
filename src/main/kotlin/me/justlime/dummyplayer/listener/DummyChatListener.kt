package me.justlime.dummyplayer.listener

import com.hypixel.hytale.server.core.Message
import me.justlime.dummyplayer.ui.UIManager
import org.jetbrains.annotations.ApiStatus
import java.util.*
import java.util.concurrent.ConcurrentHashMap

object DummyChatListener {
    const val MESSAGE_LIMIT = 18

    // Stores the last 18 messages for each dummy (Key: DummyName, Messages)
    private val chatHistory = ConcurrentHashMap<String, MutableList<Message>>()

    @ApiStatus.Internal
    fun onPacketSend(targetPlayerName: String, message: Message) {
        // Save to History
        val history = chatHistory.computeIfAbsent(targetPlayerName) {
            Collections.synchronizedList(ArrayList())
        }

        synchronized(history) {
            if (history.size >= MESSAGE_LIMIT) history.removeAt(0) // Keep limit
            history.add(message)
        }

        UIManager.onDummyMessage(targetPlayerName)
    }

    /**
     * Returns a thread-safe snapshot of the chat history.
     */
    fun getLogForUI(dummyName: String): List<Message> {
        val history = chatHistory[dummyName] ?: return emptyList()
        synchronized(history) {
            return ArrayList(history)
        }
    }

}