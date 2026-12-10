package me.justlime.dummyplayer.component

import com.hypixel.hytale.codec.Codec
import com.hypixel.hytale.codec.KeyedCodec
import com.hypixel.hytale.codec.builder.BuilderCodec
import com.hypixel.hytale.component.Component
import com.hypixel.hytale.component.ComponentType
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import me.justlime.dummyplayer.DummyPlayerPlugin
import java.util.*

class DummyPlayerComponent : Component<EntityStore> {
    var controllerUuid: UUID? = null
    var isActive: Boolean = true
    var isImmune: Boolean = false
    var isPersistent: Boolean = false
    var hitCount: Int = 0
    var totalDamageTaken: Float = 0f
    var savedSkinJson: String? = null
    var simulatedPingMs: Long = 0L

    companion object {
        val CODEC: BuilderCodec<DummyPlayerComponent> =
            BuilderCodec.builder(DummyPlayerComponent::class.java) { DummyPlayerComponent() }
                .append(
                    KeyedCodec("IsImmune", Codec.BOOLEAN),
                    { c, v -> c.isImmune = v },
                    { c -> c.isImmune }
                ).add()
                .append(
                    KeyedCodec("IsPersistent", Codec.BOOLEAN),
                    { c, v -> c.isPersistent = v },
                    { c -> c.isPersistent }
                ).add()
                .append(
                    KeyedCodec("HitCount", Codec.INTEGER),
                    { c, v -> c.hitCount = v },
                    { c -> c.hitCount }
                ).add()
                .append(
                    KeyedCodec("TotalDamageTaken", Codec.FLOAT),
                    { c, v -> c.totalDamageTaken = v },
                    { c -> c.totalDamageTaken }
                ).add()
                .append(
                    KeyedCodec("SavedSkinJson", Codec.STRING),
                    { c, v -> c.savedSkinJson = v },
                    { c -> c.savedSkinJson }
                ).add()
                .append(
                    KeyedCodec("SimulatedPingMs", Codec.LONG),
                    { c, v -> c.simulatedPingMs = v },
                    { c -> c.simulatedPingMs }
                ).add()
                .build()

        fun getComponentType(): ComponentType<EntityStore, DummyPlayerComponent> {
            return DummyPlayerPlugin.get().dummyPlayerComponentType
        }
    }

    override fun clone(): Component<EntityStore> {
        val copy = DummyPlayerComponent()
        copy.controllerUuid = controllerUuid
        copy.isActive = isActive
        copy.isImmune = isImmune
        copy.isPersistent = isPersistent
        copy.hitCount = hitCount
        copy.totalDamageTaken = totalDamageTaken
        copy.savedSkinJson = savedSkinJson
        copy.simulatedPingMs = simulatedPingMs
        return copy
    }
}
