package net.guizhanss.fastmachines.utils.items

import io.github.thebusybiscuit.slimefun4.implementation.Slimefun
import io.github.thebusybiscuit.slimefun4.utils.itemstack.ItemStackWrapper
import io.papermc.paper.datacomponent.DataComponentType
import io.papermc.paper.datacomponent.DataComponentTypes
import net.guizhanss.fastmachines.FastMachines
import net.guizhanss.fastmachines.core.items.ItemWrapper
import org.bukkit.inventory.ItemStack

private object Presentation {
    val lore = setOf<DataComponentType>(DataComponentTypes.LORE)
    val slimefun = setOf<DataComponentType>(DataComponentTypes.CUSTOM_NAME, DataComponentTypes.LORE)
}

/** Compare recipe ingredients without conflating presentation with saved storage or container state. */
fun ItemWrapper?.isSimilarTo(other: ItemStack?, checkLore: Boolean = false): Boolean {
    if (this == null || other == null) return false
    // Read-only views hold metadata outside their native delegate. Paper unwraps
    // the comparison argument once, so pass the detached recipe as that argument.
    val input = if (other is ItemStackWrapper) ItemWrapper.of(other).baseItem else other
    if (FastMachines.useBukkitItemComparison()) return input.isSimilar(baseItem)
    if (baseItem.type != input.type || baseItem.type.isAir) return false

    if (input.isSimilar(baseItem)) return true
    val original = baseItemMeta ?: return false
    // Legacy can check a native stack's typed ID without copying its entire ItemMeta.
    // Only reject here. Equal IDs still require the original metadata and component checks.
    val service = if (Slimefun.instance() != null) Slimefun.getItemDataService() else null
    val id = service?.getItemData(original)?.orElse(null)
    if (id != null && id != service.getItemData(input).orElse(null)) return false

    if (!input.hasItemMeta()) return false
    val candidate = input.itemMeta
    if (original.hasDisplayName() != candidate.hasDisplayName()) return false

    // A same-ID item can have a localized name or a machine-generated count in lore. Everything
    // else, including typed PDC, custom models, enchantments and stored items, must still match.
    if (id != null) {
        return id == service.getItemData(candidate).orElse(null) &&
            input.matchesWithoutData(baseItem, Presentation.slimefun, true)
    }

    return !checkLore && input.matchesWithoutData(baseItem, Presentation.lore, true)
}

/**
 * Returns a list of [ItemWrapper]s that all similar items are merged into one wrapper.
 */
fun Collection<ItemStack?>.countItems(): Map<ItemWrapper, Int> {
    val result = mutableMapOf<ItemWrapper, Int>()

    for (item in this) {
        if (item == null || item.type.isAir) continue

        val wrapper = ItemWrapper.of(item)
        result[wrapper] = (result[wrapper] ?: 0) + item.amount
    }

    return result
}

