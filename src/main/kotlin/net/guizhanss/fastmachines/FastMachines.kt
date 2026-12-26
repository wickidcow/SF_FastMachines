package net.guizhanss.fastmachines

import net.guizhanss.fastmachines.core.FMRegistry
import net.guizhanss.fastmachines.core.services.ConfigService
import net.guizhanss.fastmachines.core.services.IntegrationService
import net.guizhanss.fastmachines.core.services.LocalizationService
import net.guizhanss.fastmachines.implementation.groups.FMItemGroups
import net.guizhanss.fastmachines.implementation.items.FMItems
import net.guizhanss.fastmachines.implementation.listeners.CauldronListener
import net.guizhanss.fastmachines.implementation.listeners.GravityListener
import net.guizhanss.fastmachines.implementation.listeners.HopperListener
import net.guizhanss.fastmachines.implementation.listeners.PlayerProfileListener
import net.guizhanss.fastmachines.implementation.listeners.SlimefunRegistryListener
import net.guizhanss.fastmachines.implementation.setup.ResearchSetup
import net.guizhanss.fastmachines.implementation.tasks.FastMachineTickingTask
import net.guizhanss.guizhanlib.slimefun.addon.AbstractAddon
import org.bstats.bukkit.Metrics
import org.bukkit.Bukkit
import java.util.logging.Level

class FastMachines : AbstractAddon(
    GITHUB_USER, GITHUB_REPO, GITHUB_BRANCH, AUTO_UPDATE_KEY
) {

    private var librariesLoaded = false

    override fun load() {
        librariesLoaded = false
        librariesLoaded = RuntimeLibraries.load(this)
    }

    override fun enable() {
        // AbstractAddon logs load() failures but still invokes enable().
        if (!librariesLoaded) {
            logger.severe("FastMachines is disabled because its required Kotlin libraries are unavailable.")
            server.pluginManager.disablePlugin(this)
            return
        }

        logger.info("✦ ⚡ Loading FastMachines... ✦ | Maintained by wickidcow | Report issues: https://github.com/$GITHUB_USER/$GITHUB_REPO/issues")
        instance = this

        FMRegistry

        // config
        configService = ConfigService(this)
        debug("Debug mode is enabled.")

        // localization
        log(Level.INFO, "Loading language...")
        val lang = configService.lang.value
        localization = LocalizationService(this, file)
        localization.idPrefix = "FM_"
        localization.addLanguage(lang)
        if (lang != DEFAULT_LANG) {
            localization.addLanguage(DEFAULT_LANG)
        }
        log(Level.INFO, "Loaded language {0}.", lang)

        // integrations
        integrationService = IntegrationService(this)

        // item groups setup
        FMItemGroups

        // item setup
        FMItems

        // researches setup
        if (configService.enableResearches.value) {
            ResearchSetup
        }

        // listeners & tasks
        setupListeners()
        setupTasks()

        // Metrics setup
        setupMetrics()
    }

    override fun disable() {
        Bukkit.getScheduler().cancelTasks(this)
    }

    override fun autoUpdate() {
        logger.info("Automatic updates are disabled for the Albion-maintained build.")
    }

    private fun setupListeners() {
        CauldronListener(this)
        GravityListener(this)
        HopperListener(this)
        PlayerProfileListener(this)
        SlimefunRegistryListener(this)
    }

    private fun setupTasks() {
        FastMachineTickingTask()
    }

    private fun setupMetrics() {
        Metrics(this, 20046)
    }

    companion object {

        private const val GITHUB_USER = "wickidcow"
        private const val GITHUB_REPO = "SF_FastMachines"
        private const val GITHUB_BRANCH = "master"
        private const val AUTO_UPDATE_KEY = "auto-update"
        const val DEFAULT_LANG = "en-US"

        lateinit var instance: FastMachines
            private set
        lateinit var configService: ConfigService
            private set
        lateinit var localization: LocalizationService
            private set
        lateinit var integrationService: IntegrationService
            private set

        fun scheduler() = getScheduler()

        fun useBukkitItemComparison(): Boolean =
            !Companion::configService.isInitialized || configService.fmUseBukkitItemComparison.value

        fun log(level: Level, message: String) {
            instance.logger.log(level, message)
        }

        fun log(level: Level, ex: Throwable, message: String) {
            instance.logger.log(level, ex) { message }
        }

        internal fun debugEnabled(): Boolean =
            Companion::configService.isInitialized && configService.debug.value

        fun debug(message: String) {
            debugLazy { message }
        }

        // Formatting a recipe can serialize every ItemStack and its entire persistent data container.
        internal inline fun debugLazy(message: () -> String) {
            if (debugEnabled()) log(Level.INFO, "[DEBUG] ${message()}")
        }
    }
}
