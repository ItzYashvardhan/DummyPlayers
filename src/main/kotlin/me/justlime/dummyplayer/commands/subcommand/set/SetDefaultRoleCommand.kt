package me.justlime.dummyplayer.commands.subcommand.set

import com.hypixel.hytale.server.core.Message
import com.hypixel.hytale.server.core.command.system.AbstractCommand
import com.hypixel.hytale.server.core.command.system.CommandContext
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg
import com.hypixel.hytale.server.npc.asset.builder.BuilderInfo
import com.hypixel.hytale.server.npc.commands.NPCCommand
import me.justlime.dummyplayer.DummyPermission
import me.justlime.dummyplayer.DummyPlayerPlugin
import java.util.concurrent.CompletableFuture

class SetDefaultRoleCommand(private val plugin: DummyPlayerPlugin) :
    AbstractCommand("defaultrole", "Set and persist the default role for newly created dummies") {

    private val roleArg: RequiredArg<BuilderInfo> =
        withRequiredArg("role", "Default NPC role name", NPCCommand.NPC_ROLE)

    init {
        requirePermission(DummyPermission.SET)
    }

    override fun execute(context: CommandContext): CompletableFuture<Void?>? {
        val roleInfo = roleArg.get(context)
        val roleKey = roleInfo.keyName
        plugin.config.get()?.defaultRole = roleKey
        plugin.config.save()
        context.sendMessage(Message.raw("Default dummy role set to '$roleKey'"))
        return null
    }
}
