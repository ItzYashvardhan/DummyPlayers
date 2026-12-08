package me.justlime.dummyplayer.commands

import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.command.system.CommandSender
import com.hypixel.hytale.server.core.command.system.ParseResult
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes
import com.hypixel.hytale.server.core.command.system.arguments.types.SingleArgumentType
import com.hypixel.hytale.server.core.command.system.suggestion.SuggestionResult
import com.hypixel.hytale.server.core.universe.PlayerRef
import me.justlime.dummyplayer.service.DummyPlayerService

fun dummyArgumentType(): SingleArgumentType<PlayerRef> {
    return object : SingleArgumentType<PlayerRef>(
        "dummy_name",
        "Provide Dummy Name",
        "dummy1", "dummy2"
    ) {
        override fun parse(input: String, parseResult: ParseResult): PlayerRef? {
            val dummyRef = DummyPlayerService.getDummy(input)
            if (dummyRef == null) {
                parseResult.fail(Message.raw("Could not find a dummy named '$input'."))
                return null
            }
            return dummyRef
        }

        override fun suggest(sender: CommandSender, textAlreadyEntered: String, numParametersTyped: Int, result: SuggestionResult) {
            val lowerInput = textAlreadyEntered.lowercase()
            DummyPlayerService.getDummyNames().forEach { dummyName ->
                if (dummyName.lowercase().startsWith(lowerInput)) {
                    result.suggest(dummyName)
                }
            }
        }

        override fun getSuggestionValueCount(): Int {
            val size = DummyPlayerService.getDummyNames().size
            return if (size > 0) size else 1
        }
    }
}