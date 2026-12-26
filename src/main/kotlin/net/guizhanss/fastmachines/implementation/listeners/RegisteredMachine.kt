package net.guizhanss.fastmachines.implementation.listeners

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem
import io.github.thebusybiscuit.slimefun4.implementation.Slimefun
import org.bukkit.Location

// Use the normal block controller so an uncached record still follows the configured load policy.
// The registration ID lives on the record. These protection events need no inventory or metadata.
internal fun registeredMachine(location: Location): SlimefunItem? {
    val record = Slimefun.getDatabaseManager().blockDataController.getBlockData(location) ?: return null
    return SlimefunItem.getById(record.sfId)
}
