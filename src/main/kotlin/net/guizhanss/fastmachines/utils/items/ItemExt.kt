package net.guizhanss.fastmachines.utils.items

import io.github.thebusybiscuit.slimefun4.implementation.Slimefun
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
    if (FastMachines.useBukkitItemComparison()) return baseItem.isSimilar(other)
    if (baseItem.type != other.type || baseItem.type.isAir) return false

    val original = baseItemMeta ?: return baseItem.isSimilar(other)
    if (!other.hasItemMeta()) return false
    val candidate = other.itemMeta
    if (original.hasDisplayName() != candidate.hasDisplayName()) return false

    // A same-ID item can have a localized name or a machine-generated count in lore. Everything
    // else, including typed PDC, custom models, enchantments and stored items, must still match.
    if (Slimefun.instance() != null) {
        val service = Slimefun.getItemDataService()
        val id = service.getItemData(original)
        if (id.isPresent) {
            return id == service.getItemData(candidate) &&
                baseItem.matchesWithoutData(other, Presentation.slimefun, true)
        }
    }

    return if (checkLore) baseItem.isSimilar(other)
    else baseItem.matchesWithoutData(other, Presentation.lore, true)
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

