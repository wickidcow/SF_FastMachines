package net.guizhanss.fastmachines.implementation.listeners

import io.github.thebusybiscuit.slimefun4.api.events.SlimefunItemRegistryFinalizedEvent
import net.guizhanss.fastmachines.FastMachines
import net.guizhanss.fastmachines.core.FMRegistry
import net.guizhanss.fastmachines.core.recipes.loaders.VanillaRecipeBatch
import org.bukkit.Bukkit
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import java.util.logging.Level

class SlimefunRegistryListener(plugin: FastMachines) : Listener {

    init {
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onRegistryLoaded(e: SlimefunItemRegistryFinalizedEvent) {
        val batch = VanillaRecipeBatch { Bukkit.getServer().recipeIterator() }
        for (machine in FMRegistry.enabledFastMachines) {
            FastMachines.debugLazy { "Registering recipes for ${machine.javaClass.simpleName}" }
            try {
                batch.load(machine)
                machine.lockRecipes()
            } catch (ex: Exception) {
                FastMachines.log(
                    Level.SEVERE,
                    ex,
                    "An error has occurred while registering recipes for ${machine.javaClass.simpleName}",
                )
            }
        }
    }
}
