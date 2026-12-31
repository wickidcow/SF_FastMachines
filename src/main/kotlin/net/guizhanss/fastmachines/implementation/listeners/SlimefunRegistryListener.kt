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
        val started = System.nanoTime()
        var slowest = 0L
        var slowestId = ""
        var registered = 0
        val batch = VanillaRecipeBatch { Bukkit.getServer().recipeIterator() }
        for (machine in FMRegistry.enabledFastMachines) {
            FastMachines.debugLazy { "Registering recipes for ${machine.javaClass.simpleName}" }
            val before = System.nanoTime()
            try {
                batch.load(machine)
                machine.lockRecipes()
                registered += machine.recipes.size
            } catch (ex: Exception) {
                FastMachines.log(
                    Level.SEVERE,
                    ex,
                    "An error has occurred while registering recipes for ${machine.javaClass.simpleName}",
                )
            }
            val elapsed = System.nanoTime() - before
            if (elapsed > slowest) {
                slowest = elapsed
                slowestId = machine.id
            }
        }
        val totalMs = (System.nanoTime() - started) / 1_000_000
        if (totalMs >= 1000 || FastMachines.debugEnabled()) {
            FastMachines.log(
                Level.INFO,
                "Registered $registered recipes in ${totalMs}ms. Slowest machine $slowestId took ${slowest / 1_000_000}ms."
            )
        }
    }
}
