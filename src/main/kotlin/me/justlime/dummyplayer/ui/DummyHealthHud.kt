package me.justlime.dummyplayer.ui

import com.hypixel.hytale.server.core.entity.entities.player.hud.CustomUIHud
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder
import com.hypixel.hytale.server.core.universe.PlayerRef
import kotlin.math.roundToInt

data class DummyHealthSnapshot(
    val dummyName: String,
    val roleName: String,
    val currentHp: Float,
    val maxHp: Float,
    val isDead: Boolean,
    val isImmune: Boolean,
    val hitCount: Int,
    val totalDamageTaken: Float
)

class DummyHealthHud(
    playerRef: PlayerRef,
    private var snapshot: DummyHealthSnapshot
) : CustomUIHud(playerRef, KEY) {

    companion object {
        const val KEY = "DummyHealthHud"
        const val UI_PATH = "Hud/Dummy/DummyHealthHud.ui"
    }

    override fun build(commandBuilder: UICommandBuilder) {
        commandBuilder.append(UI_PATH)
        applySnapshot(commandBuilder, snapshot)
    }

    fun updateSnapshot(next: DummyHealthSnapshot) {
        snapshot = next
        val commandBuilder = UICommandBuilder()
        applySnapshot(commandBuilder, next)
        update(false, commandBuilder)
    }

    private fun applySnapshot(commandBuilder: UICommandBuilder, data: DummyHealthSnapshot) {
        commandBuilder.set("#DummyNameLabel.Text", data.dummyName)

        val roleLabel = data.roleName.ifBlank { "PLAYER" }
        val statusText = buildString {
            append(roleLabel)
            if (data.isDead) {
                append(" | DEAD")
            } else if (data.isImmune) {
                append(" | IMMUNE")
            }
        }
        commandBuilder.set("#StatusLabel.Text", statusText)

        val displayHp = if (data.isDead) 0f else data.currentHp.coerceAtLeast(0f)
        val fraction = if (data.isDead || data.maxHp <= 0f) {
            0f
        } else {
            (displayHp / data.maxHp).coerceIn(0f, 1f)
        }
        commandBuilder.set("#HealthBar.Value", fraction)

        val hpText = buildString {
            append("${formatValue(displayHp)} / ${formatValue(data.maxHp)} HP")
            if (data.isImmune) {
                append("  |  Hits: ${data.hitCount} (${formatValue(data.totalDamageTaken)} dmg)")
            } else if (data.isDead) {
                append("  (Dead)")
            }
        }
        commandBuilder.set("#HealthTextLabel.Text", hpText)
    }

    private fun formatValue(value: Float): String {
        val rounded = (value * 10f).roundToInt() / 10f
        return if (rounded % 1f == 0f) rounded.toInt().toString() else rounded.toString()
    }
}
