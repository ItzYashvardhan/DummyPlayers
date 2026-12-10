package me.justlime.dummyplayer

import com.hypixel.hytale.component.ComponentType
import com.hypixel.hytale.event.EventPriority
import com.hypixel.hytale.server.core.event.events.ShutdownEvent
import com.hypixel.hytale.server.core.plugin.JavaPlugin
import com.hypixel.hytale.server.core.plugin.JavaPluginInit
import com.hypixel.hytale.server.core.universe.world.events.AllWorldsLoadedEvent
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.core.util.Config
import me.justlime.dummyplayer.commands.CommandManager
import me.justlime.dummyplayer.component.DummyPlayerComponent
import me.justlime.dummyplayer.component.DummyRespawnTimerComponent
import me.justlime.dummyplayer.configuration.DummyPlayerConfig
import me.justlime.dummyplayer.listener.ListenerManager
import me.justlime.dummyplayer.npc.DummyNpcRegistry
import me.justlime.dummyplayer.service.DummyPlayerService
import me.justlime.dummyplayer.system.DummyChainStartSelectSystem
import me.justlime.dummyplayer.system.DummyDeathSystem
import me.justlime.dummyplayer.system.DummyHealthHudTickSystem
import me.justlime.dummyplayer.system.DummyImmunePostApplySystem
import me.justlime.dummyplayer.system.DummyImmunePreApplySystem
import me.justlime.dummyplayer.system.DummyKillFeedDecedentSystem
import me.justlime.dummyplayer.system.DummyRespawnTickingSystem
import me.justlime.dummyplayer.system.DummySelectHelper
import me.justlime.dummyplayer.system.DummySelectInteractionSystem
import org.bstats.charts.SimplePie
import org.bstats.hytale.Metrics

class DummyPlayerPlugin(init: JavaPluginInit) : JavaPlugin(init) {
    companion object {
        lateinit var instance: DummyPlayerPlugin
        fun get(): DummyPlayerPlugin {
            return instance
        }

    }

    lateinit var dummyPlayerComponentType: ComponentType<EntityStore, DummyPlayerComponent>
        private set

    lateinit var dummyRespawnTimerComponentType: ComponentType<EntityStore, DummyRespawnTimerComponent>
        private set

    val config: Config<DummyPlayerConfig?> = this.withConfig("DummyPlayerConfig", DummyPlayerConfig.CODEC)

    init {
        instance = this
        logger.atInfo().log("Hello from " + this.name + " version " + this.manifest.version.toString())
    }

    override fun setup() {
        super.setup()
//        SelectInteraction.SNAPSHOT_SOURCE = SelectInteraction.SnapshotSource.SERVER
        config;
        registerComponent()
        DummyNpcRegistry.register()
        CommandManager.registerCommands(this)
        val listener = ListenerManager(this)
        listener.register()
        listener.eventTest()
        DummySelectHelper.init()
        entityStoreRegistry.registerSystem(DummyDeathSystem())
        entityStoreRegistry.registerSystem(DummyRespawnTickingSystem())
        entityStoreRegistry.registerSystem(DummyKillFeedDecedentSystem())
        entityStoreRegistry.registerSystem(DummySelectInteractionSystem())
        entityStoreRegistry.registerSystem(DummyChainStartSelectSystem())
        entityStoreRegistry.registerSystem(DummyImmunePreApplySystem())
        entityStoreRegistry.registerSystem(DummyImmunePostApplySystem())
        entityStoreRegistry.registerSystem(DummyHealthHudTickSystem())

        eventRegistry.register(AllWorldsLoadedEvent::class.java) {
            DummyPlayerService.restorePersistentDummies()
        }
        eventRegistry.register(EventPriority.FIRST, ShutdownEvent::class.java) {
            DummyPlayerService.shutdownAllDummies()
            config.save()
        }

        setupMetrics()
    }

    override fun shutdown() {
        DummyPlayerService.saveAllPersistentDummies()
        config.save()
        super.shutdown()
    }

    private fun setupMetrics() {
        val pluginId = 29863
        val metrics = Metrics(this, pluginId);
        metrics.addCustomChart(SimplePie("dummy_count") {
            DummyPlayerService.getDummyNames().size.toString()
        })
    }

    private fun registerComponent() {
        dummyPlayerComponentType = this.entityStoreRegistry.registerComponent(
            DummyPlayerComponent::class.java,
            "DummyPlayer",
            DummyPlayerComponent.CODEC
        )
        dummyRespawnTimerComponentType = this.entityStoreRegistry.registerComponent(
            DummyRespawnTimerComponent::class.java,
            ::DummyRespawnTimerComponent
        )
    }
}
