package me.justlime.dummyplayer.configuration

import com.hypixel.hytale.codec.Codec
import com.hypixel.hytale.codec.KeyedCodec
import com.hypixel.hytale.codec.builder.BuilderCodec

class DummyPlayerConfig {

    var respawnTimerValue: Float = 3.0f

    companion object {
        val CODEC: BuilderCodec<DummyPlayerConfig> =
            BuilderCodec.builder(DummyPlayerConfig::class.java) { DummyPlayerConfig() }
                .append(
                    KeyedCodec("DefaultRespawnTimer", Codec.FLOAT),
                    { config, value -> config.respawnTimerValue = value },
                    { config -> config.respawnTimerValue }
                ).add()
                .build()
    }
}