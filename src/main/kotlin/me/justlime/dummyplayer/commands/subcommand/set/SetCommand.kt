package me.justlime.dummyplayer.commands.subcommand.set

import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection
import com.hypixel.hytale.server.core.permissions.HytalePermissions
import me.justlime.dummyplayer.DummyPermission
import me.justlime.dummyplayer.DummyPlayerPlugin

class SetCommand(plugin: DummyPlayerPlugin) : AbstractCommandCollection("set", "Set dummy properties") {
    init {
        requirePermission(DummyPermission.SET)
        addSubCommand(SetSpawnCommand())
        addSubCommand(SetRespawnTimerCommand(plugin))
        addSubCommand(SetSkinCommand())
        addSubCommand(SetRoleCommand())
        addSubCommand(SetDefaultRoleCommand(plugin))
        addSubCommand(SetImmuneCommand())
        addSubCommand(SetPersistentCommand())
    }
}