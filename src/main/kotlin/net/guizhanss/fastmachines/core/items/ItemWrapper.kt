package net.guizhanss.fastmachines.core.items

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem
import io.github.thebusybiscuit.slimefun4.utils.itemstack.ItemStackWrapper
import java.util.IdentityHashMap
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.ItemMeta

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

    // Keep the lazy, nullable snapshot on the wrapper instead of allocating a
    // delegate and initializer for every ingredient. Publish metadata before the flag.
    @Volatile private var metaReady = false
    private var metadata: ItemMeta? = null

    val baseItemMeta: ItemMeta?
        get() {
            if (!metaReady) readMeta()
            return metadata
        }

    @Synchronized
    private fun readMeta() {
        if (metaReady) return
        metadata = if (baseItem.hasItemMeta()) baseItem.itemMeta else null
        metaReady = true
    }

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

    // Use a cache only during one registration sort. Resolve the live item first:
    // different templates can have the same material, and only display text is shared.
    @JvmOverloads
    internal fun displayLabel(suffix: String, labels: IdentityHashMap<Any, String>? = null): String {
        val sf = SlimefunItem.getByItem(baseItem)
        if (sf != null) {
            labels?.get(sf)?.let { return it }
            return "ItemWrapper(slimefunId=${sf.id})$suffix".also { labels?.put(sf, it) }
        }
        val type = baseItem.type
        val meta = baseItemMeta
        if (meta != null) return "ItemWrapper(type=$type, meta=$meta)$suffix"
        labels?.get(type)?.let { return it }
        return "ItemWrapper(type=$type)$suffix".also { labels?.put(type, it) }
    }
}
