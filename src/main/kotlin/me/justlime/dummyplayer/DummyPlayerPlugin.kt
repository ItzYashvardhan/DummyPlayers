package me.justlime.dummyplayer

import com.hypixel.hytale.component.ComponentType
import com.hypixel.hytale.server.core.plugin.JavaPlugin
import com.hypixel.hytale.server.core.plugin.JavaPluginInit
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore
import com.hypixel.hytale.server.core.util.Config
import me.justlime.dummyplayer.commands.CommandManager
import me.justlime.dummyplayer.component.DummyPlayerComponent
import me.justlime.dummyplayer.component.DummyRespawnTimerComponent
import me.justlime.dummyplayer.configuration.DummyPlayerConfig
import me.justlime.dummyplayer.listener.ListenerManager
import me.justlime.dummyplayer.service.DummyPlayerService
import me.justlime.dummyplayer.system.DummyChainStartSelectSystem
import me.justlime.dummyplayer.system.DummyDeathSystem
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
        setupMetrics()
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
            ::DummyPlayerComponent
        )
        dummyRespawnTimerComponentType = this.entityStoreRegistry.registerComponent(
            DummyRespawnTimerComponent::class.java,
            ::DummyRespawnTimerComponent
        )
    }
}
