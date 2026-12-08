package me.justlime.dummyplayer.commands.subcommand.set

import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection
import me.justlime.dummyplayer.DummyPermission

class SetSkinCommand : AbstractCommandCollection("skin", "Update a dummy's skin") {
    init {
        requirePermission(DummyPermission.SET)
        addUsageVariant(SetSkinDefaultVariant())
        addUsageVariant(SetSkinPlayerVariant())
    }
}