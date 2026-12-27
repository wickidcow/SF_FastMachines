package net.guizhanss.fastmachines.core.items

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem
import io.github.thebusybiscuit.slimefun4.utils.itemstack.ItemStackWrapper
import org.bukkit.Material
import org.bukkit.inventory.ItemStack

/**
 * Immutable amount-one identity used as a map key.
 *
 * Equality intentionally uses Bukkit's strict [ItemStack.isSimilar] contract so it remains
 * consistent with [hashCode]. Configurable recipe matching is handled by RecipeChoice instead.
 */
@ConsistentCopyVisibility
data class ItemWrapper private constructor(
    val baseItem: ItemStack,
) {

    companion object {
        fun of(item: ItemStack): ItemWrapper {
            val baseItem = if (item is ItemStackWrapper) {
                ItemStack(item.type).apply {
                    if (item.hasItemMeta()) itemMeta = item.itemMeta
                    amount = 1
                }
            } else {
                item.clone().apply { amount = 1 }
            }
            return ItemWrapper(baseItem)
        }

        fun of(material: Material) = ItemWrapper(ItemStack(material))
    }

    // baseItem is an owned, amount-one snapshot. Registry sorting and exact
    // component matches need no Bukkit ItemMeta for identified Slimefun items.
    val baseItemMeta by lazy { if (baseItem.hasItemMeta()) baseItem.itemMeta else null }
    private val itemHash = baseItem.hashCode()

    override fun equals(other: Any?) = other is ItemWrapper && baseItem.isSimilar(other.baseItem)

    override fun hashCode() = itemHash

    override fun toString(): String {
        val sf = SlimefunItem.getByItem(baseItem)
        if (sf != null) return "ItemWrapper(slimefunId=${sf.id})"
        val meta = baseItemMeta
        return "ItemWrapper(type=${baseItem.type}${if (meta != null) ", meta=$meta" else ""})"
    }
}
