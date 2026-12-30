package net.guizhanss.fastmachines.core.recipes.choices

import net.guizhanss.fastmachines.core.items.ItemWrapper
import org.bukkit.inventory.ItemStack

/**
 * Only used by workbench loaders. Allocation still reserves the original input
 * wrapper and consumes its exact metadata, including when choices overlap.
 */
internal data class CraftingChoice(internal val exact: ExactChoice) : RecipeChoice by exact {
    override fun isValidItem(item: ItemStack): Boolean =
        CraftingIngredients.override(item, exact.item.baseItem, false) ?: exact.isValidItem(item)

    override fun maxCraftableAmount(availableItems: Map<ItemWrapper, Int>): Int =
        availableItems.entries.filter { isValidItem(it.key.baseItem) }.sumOf { it.value } / exact.amount
}
