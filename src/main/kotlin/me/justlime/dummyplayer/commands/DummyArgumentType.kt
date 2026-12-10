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

internal val DUMMY_BULK_SUFFIX_REGEX = Regex("_\\d+$")

internal fun matchesDummyBulkBase(candidate: String, baseName: String): Boolean {
    if (candidate.equals(baseName, ignoreCase = true)) return true
    val matchRegex = Regex("^${Regex.escape(baseName)}_\\d+$", RegexOption.IGNORE_CASE)
    return matchRegex.matches(candidate)
}

fun dummyTargetArgumentType(): SingleArgumentType<String> {
    return object : SingleArgumentType<String>(
        "dummy_target",
        "Provide Dummy Name, Base Name, * or all",
        "dummy1", "dummy", "*", "all"
    ) {
        override fun parse(input: String, parseResult: ParseResult): String? {
            val trimmed = input.trim()
            if (trimmed == "*" || trimmed.equals("all", ignoreCase = true)) {
                return trimmed
            }

            val exactDummy = DummyPlayerService.getDummy(trimmed)
            if (exactDummy != null) {
                return exactDummy.username
            }

            val hasMatchingBulk = DummyPlayerService.getDummyNames().any { matchesDummyBulkBase(it, trimmed) }
            if (hasMatchingBulk) {
                return trimmed
            }

            parseResult.fail(Message.raw("Could not find a dummy named '$input'."))
            return null
        }

        override fun suggest(
            sender: CommandSender,
            textAlreadyEntered: String,
            numParametersTyped: Int,
            result: SuggestionResult
        ) {
            val lowerInput = textAlreadyEntered.lowercase()
            val names = DummyPlayerService.getDummyNames()
            val suggestions = linkedSetOf<String>()
            suggestions.addAll(names)
            names.forEach { name ->
                val base = name.replace(DUMMY_BULK_SUFFIX_REGEX, "")
                if (base.isNotEmpty()) {
                    suggestions.add(base)
                }
            }
            suggestions.add("*")
            suggestions.add("all")

            suggestions.forEach { suggestion ->
                if (suggestion.lowercase().startsWith(lowerInput)) {
                    result.suggest(suggestion)
                }
            }
        }

        override fun getSuggestionValueCount(): Int {
            val size = DummyPlayerService.getDummyNames().size + 2
            return if (size > 0) size else 2
        }
    }
}

fun dummyHudTargetArgumentType(): SingleArgumentType<String> {
    return object : SingleArgumentType<String>(
        "dummy_or_off",
        "Provide Dummy Name or 'off' to hide the HUD",
        "dummy1", "off"
    ) {
        override fun parse(input: String, parseResult: ParseResult): String? {
            val trimmed = input.trim()
            if (trimmed.equals("off", ignoreCase = true) ||
                trimmed.equals("clear", ignoreCase = true) ||
                trimmed.equals("hide", ignoreCase = true)
            ) {
                return "off"
            }

            val dummyRef = DummyPlayerService.getDummy(trimmed)
            if (dummyRef == null) {
                parseResult.fail(Message.raw("Could not find a dummy named '$input' (or use 'off' to hide HUD)."))
                return null
            }
            return dummyRef.username
        }

        override fun suggest(
            sender: CommandSender,
            textAlreadyEntered: String,
            numParametersTyped: Int,
            result: SuggestionResult
        ) {
            val lowerInput = textAlreadyEntered.lowercase()
            val suggestions = linkedSetOf<String>()
            suggestions.addAll(DummyPlayerService.getDummyNames())
            suggestions.add("off")
            suggestions.forEach { option ->
                if (option.lowercase().startsWith(lowerInput)) {
                    result.suggest(option)
                }
            }
        }

        override fun getSuggestionValueCount(): Int {
            return DummyPlayerService.getDummyNames().size + 1
        }
    }
}