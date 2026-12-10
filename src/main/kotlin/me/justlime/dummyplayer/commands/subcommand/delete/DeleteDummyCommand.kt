package me.justlime.dummyplayer.commands.subcommand.delete

import com.hypixel.hytale.component.Ref
import com.hypixel.hytale.component.Store
import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.command.system.CommandContext
import com.hypixel.hytale.server.core.command.system.arguments.system.OptionalArg
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand
import com.hypixel.hytale.server.core.universe.PlayerRef
import com.hypixel.hytale.server.core.universe.world.World
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.DummyPermission
import me.justlime.dummyplayer.commands.DUMMY_BULK_SUFFIX_REGEX
import me.justlime.dummyplayer.commands.dummyTargetArgumentType
import me.justlime.dummyplayer.commands.matchesDummyBulkBase
import me.justlime.dummyplayer.service.DummyPlayerService

class DeleteDummyCommand : AbstractPlayerCommand("delete", "Delete a dummy player") {

    var nameArgument: RequiredArg<String> = withRequiredArg(
        "name",
        "Provide Dummy Name, Base Name, * or all",
        dummyTargetArgumentType()
    )
    var bulkArgument: OptionalArg<Boolean> =
        withOptionalArg("bulk", "Delete all dummies matching base name or all dummies with * / all", ArgTypes.BOOLEAN)

    init {
        requirePermission(DummyPermission.DELETE)
    }

    override fun execute(
        context: CommandContext,
        store: Store<EntityStore?>,
        refStore: Ref<EntityStore?>,
        playerRef: PlayerRef,
        world: World
    ) {
        val rawName = nameArgument.get(context)?.trim()
        if (rawName.isNullOrEmpty()) {
            context.sendMessage(Message.raw("Please provide a dummy name, base name, * or all."))
            return
        }

        val bulk = bulkArgument.get(context) ?: false
        val allNames = DummyPlayerService.getDummyNames().toList()

        val isDeleteAllKeyword = rawName == "*" ||
            (rawName.equals("all", ignoreCase = true) && DummyPlayerService.getDummy(rawName) == null)

        if (isDeleteAllKeyword) {
            if (allNames.isEmpty()) {
                context.sendMessage(Message.raw("No dummies found to delete."))
                return
            }

            if (!bulk) {
                context.sendMessage(Message.raw("To delete all dummies, you must set the bulk argument to true: /dummy delete * --bulk=true (or /dummy delete all --bulk=true)"))
                return
            }

            var count = 0
            allNames.forEach { dummyName ->
                if (DummyPlayerService.deleteDummy(dummyName)) {
                    count++
                }
            }
            context.sendMessage(Message.raw("Deleted all dummies ($count total)."))
            return
        }

        if (bulk) {
            val (baseName, toDelete) = resolveBulkTargets(rawName, allNames)

            if (toDelete.isEmpty()) {
                context.sendMessage(Message.raw("Could not find any bulk dummies with base name: $baseName"))
                return
            }

            var count = 0
            toDelete.forEach { dummyName ->
                if (DummyPlayerService.deleteDummy(dummyName)) {
                    count++
                }
            }
            context.sendMessage(Message.raw("Deleted $count bulk dummies for base name: $baseName"))
            return
        }

        if (DummyPlayerService.deleteDummy(rawName)) {
            context.sendMessage(Message.raw("Deleted dummy player: $rawName"))
        } else if (allNames.any { matchesDummyBulkBase(it, rawName) }) {
            context.sendMessage(Message.raw("Could not find dummy player: $rawName. Use --bulk=true to delete matching bulk dummies."))
        } else {
            context.sendMessage(Message.raw("Could not find dummy player: $rawName"))
        }
    }

    private fun resolveBulkTargets(input: String, allNames: List<String>): Pair<String, List<String>> {
        val exactMatches = allNames.filter { matchesDummyBulkBase(it, input) }
        val stripped = input.replace(DUMMY_BULK_SUFFIX_REGEX, "")
        if (stripped.isNotEmpty() && stripped != input && exactMatches.size <= 1) {
            val strippedMatches = allNames.filter { matchesDummyBulkBase(it, stripped) }
            if (strippedMatches.isNotEmpty()) {
                return stripped to strippedMatches
            }
        }
        return input to exactMatches
    }
}