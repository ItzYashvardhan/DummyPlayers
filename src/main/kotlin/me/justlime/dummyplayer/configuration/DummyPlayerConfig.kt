package me.justlime.dummyplayer.configuration

import com.hypixel.hytale.codec.Codec
import com.hypixel.hytale.codec.KeyedCodec
import com.hypixel.hytale.codec.builder.BuilderCodec
import java.util.Locale

class DummyPlayerConfig {

    data class PersistentDummyRecord(
        val username: String,
        val ping: Long = 0L,
        val worldName: String? = null,
        val roleName: String = DEFAULT_ROLE
    ) {
        fun serialize(): String {
            return listOf(
                username.replace("|", "_"),
                ping.toString(),
                (worldName ?: "").replace("|", "_"),
                roleName.replace("|", "_")
            ).joinToString("|")
        }

        companion object {
            fun parse(raw: String): PersistentDummyRecord? {
                val parts = raw.split('|')
                val username = parts.getOrNull(0)?.trim().orEmpty()
                if (username.isEmpty()) return null
                val ping = parts.getOrNull(1)?.toLongOrNull() ?: 0L
                val worldName = parts.getOrNull(2)?.takeIf { it.isNotBlank() }
                val roleName = parts.getOrNull(3)?.takeIf { it.isNotBlank() } ?: DEFAULT_ROLE
                return PersistentDummyRecord(username, ping, worldName, roleName)
            }
        }
    }

    var respawnTimerValue: Float = 3.0f
    var defaultRole: String = DEFAULT_ROLE
    var persistentDummies: Array<String> = emptyArray()

    fun resolvedDefaultRole(): String = defaultRole.trim().ifEmpty { DEFAULT_ROLE }

    fun getPersistentRecords(): List<PersistentDummyRecord> {
        return persistentDummies.mapNotNull { PersistentDummyRecord.parse(it) }
    }

    fun upsertPersistentRecord(record: PersistentDummyRecord) {
        val normalized = record.username.trim().lowercase(Locale.ROOT)
        val filtered = getPersistentRecords().filterNot {
            it.username.trim().lowercase(Locale.ROOT) == normalized
        }.toMutableList()
        filtered.add(record)
        persistentDummies = filtered.map { it.serialize() }.toTypedArray()
    }

    fun removePersistentRecord(username: String): Boolean {
        val normalized = username.trim().lowercase(Locale.ROOT)
        val existing = getPersistentRecords()
        val updated = existing.filterNot { it.username.trim().lowercase(Locale.ROOT) == normalized }
        if (updated.size == existing.size) return false
        persistentDummies = updated.map { it.serialize() }.toTypedArray()
        return true
    }

    fun isPersistentUsername(username: String): Boolean {
        val normalized = username.trim().lowercase(Locale.ROOT)
        return getPersistentRecords().any { it.username.trim().lowercase(Locale.ROOT) == normalized }
    }

    companion object {
        const val DEFAULT_ROLE = "Dummy_Player"

        val CODEC: BuilderCodec<DummyPlayerConfig> =
            BuilderCodec.builder(DummyPlayerConfig::class.java) { DummyPlayerConfig() }
                .append(
                    KeyedCodec("DefaultRespawnTimer", Codec.FLOAT),
                    { config, value -> config.respawnTimerValue = value },
                    { config -> config.respawnTimerValue }
                ).add()
                .append(
                    KeyedCodec("DefaultRole", Codec.STRING),
                    { config, value -> config.defaultRole = value ?: DEFAULT_ROLE },
                    { config -> config.defaultRole }
                ).add()
                .append(
                    KeyedCodec("PersistentDummies", Codec.STRING_ARRAY),
                    { config, value -> config.persistentDummies = value ?: emptyArray() },
                    { config -> config.persistentDummies }
                ).add()
                .build()
    }
}