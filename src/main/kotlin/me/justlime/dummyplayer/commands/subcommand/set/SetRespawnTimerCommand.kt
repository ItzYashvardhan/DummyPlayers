package me.justlime.dummyplayer.commands.subcommand.set

import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.command.system.AbstractCommand
import com.hypixel.hytale.server.core.command.system.CommandContext
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes
import com.hypixel.hytale.server.core.permissions.HytalePermissions
import me.justlime.dummyplayer.DummyPermission
import me.justlime.dummyplayer.DummyPlayerPlugin
import java.util.concurrent.CompletableFuture

class SetRespawnTimerCommand(private val plugin: DummyPlayerPlugin) : AbstractCommand("timer", "Set Dummy Respawn Timer") {
    private val timerArgument: RequiredArg<Float> = withRequiredArg("timer", "Respawn timer in seconds", ArgTypes.FLOAT)

    init {
        requirePermission(DummyPermission.SET)
    }

    override fun execute(context: CommandContext): CompletableFuture<Void?>? {
        val timer = timerArgument.get(context)
        plugin.config.get()?.respawnTimerValue = timer
        plugin.config.save()
        context.sendMessage(Message.raw("Dummy respawn timer set to $timer seconds."))
        return null
    }
}