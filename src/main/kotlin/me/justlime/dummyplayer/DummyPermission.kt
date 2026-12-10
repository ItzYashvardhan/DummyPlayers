package me.justlime.dummyplayer

object DummyPermission {
    const val NAMESPACE: String = "dummy"
    const val COMMAND_BASE: String = "$NAMESPACE.command"

    const val SET = "$COMMAND_BASE.set"
    const val CHAT = "$COMMAND_BASE.chat"
    const val CREATE = "$COMMAND_BASE.create"
    const val CLONE = "$COMMAND_BASE.clone"
    const val DELETE = "$COMMAND_BASE.delete"
    const val HUD = "$COMMAND_BASE.hud"


    fun fromCommand(input: String): String{
        return "$COMMAND_BASE.$input"
    }

}