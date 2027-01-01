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
        // Live stock maps keep eager hashes. Registration can delay the hash of an
        // owned ingredient until a lookup, grouping or consumption plan actually needs it.
        fun of(item: ItemStack): ItemWrapper = ingredient(item).also { it.hashCode() }

        internal fun ingredient(item: ItemStack): ItemWrapper {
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

        internal fun ingredient(material: Material) = ItemWrapper(ItemStack(material))

        fun of(material: Material) = ingredient(material).also { it.hashCode() }
    }

    // baseItem is an owned, amount-one snapshot. Registry sorting and exact
    // component matches need no Bukkit ItemMeta for identified Slimefun items.
    val baseItemMeta by lazy { if (baseItem.hasItemMeta()) baseItem.itemMeta else null }
    // Small recipe grids compare detached snapshots directly. Avoid hashing every
    // component until the wrapper is actually used as a key, without allocating a
    // lazy delegate on the live inventory path. Zero is a valid (uncached) hash.
    @Volatile private var itemHash = 0

    override fun equals(other: Any?) = other is ItemWrapper && baseItem.isSimilar(other.baseItem)

    override fun hashCode(): Int {
        val cached = itemHash
        if (cached != 0) return cached
        return baseItem.hashCode().also { itemHash = it }
    }

    override fun toString(): String = displayLabel("")

    // Render the sort suffix with the label, without building a second copy of a long name.
    internal fun displayLabel(suffix: String): String {
        val sf = SlimefunItem.getByItem(baseItem)
        if (sf != null) return "ItemWrapper(slimefunId=${sf.id})$suffix"
        val meta = baseItemMeta
        return "ItemWrapper(type=${baseItem.type}${if (meta != null) ", meta=$meta" else ""})$suffix"
    }
}
