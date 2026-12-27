package net.guizhanss.fastmachines.utils.items

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem
import org.bukkit.World
import org.bukkit.inventory.ItemStack

fun String.getSfItem(): SlimefunItem? =
    SlimefunItem.getById(this.uppercase())

fun ItemStack.isDisabled(): Boolean = SlimefunItem.getByItem(this)?.isDisabled == true

fun ItemStack.isDisabledIn(world: World): Boolean = SlimefunItem.getByItem(this)?.isDisabledIn(world) == true
