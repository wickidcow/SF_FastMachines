package net.guizhanss.fastmachines.core.recipes.loaders

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem
import io.github.thebusybiscuit.slimefun4.core.multiblocks.MultiBlockMachine
import java.util.IdentityHashMap
import net.guizhanss.fastmachines.core.items.ItemWrapper
import net.guizhanss.fastmachines.core.recipes.choices.CraftingChoice
import net.guizhanss.fastmachines.core.recipes.choices.ExactChoice
import net.guizhanss.fastmachines.core.recipes.raw.RawRecipe
import net.guizhanss.fastmachines.implementation.items.machines.base.BaseFastMachine
import net.guizhanss.fastmachines.utils.items.countItems
import org.bukkit.inventory.ItemStack

// A recipe can use the same stack object in several slots. Snapshot it once per
// grid, then let ItemWrapper's strict equality merge equal but independent stacks.
// Never retain references across recipes or use this shortcut for live inventories.
internal fun Array<out ItemStack?>.countRecipeInputs(): Map<ItemWrapper, Int> {
    if (size < 2) return asList().countItems()

    val snapshots = IdentityHashMap<ItemStack, ItemWrapper>(size)
    val counts = linkedMapOf<ItemWrapper, Int>()
    for (item in this) {
        if (item == null || item.type.isAir) continue
        val key = snapshots.getOrPut(item) { ItemWrapper.of(item) }
        counts.merge(key, item.amount, Int::plus)
    }
    return counts
}

internal fun Array<out ItemStack?>.exactRecipeInputs(): List<ExactChoice> = GridInputs().count(this)

// One counter per multiblock load. Reuse the small lookup tables, never the ingredients.
internal class GridInputs {
    private val snapshots = IdentityHashMap<ItemStack, Int>(9)
    private val items = ArrayList<ItemWrapper>(9)
    private val amounts = IntArray(9)

    fun count(grid: Array<out ItemStack?>): List<ExactChoice> = collect(grid) { it }

    fun workbench(grid: Array<out ItemStack?>): List<CraftingChoice> = collect(grid, ::CraftingChoice)

    // Build the final list directly. Keep the workbench matcher around the exact, owned ingredient.
    private inline fun <T> collect(grid: Array<out ItemStack?>, wrap: (ExactChoice) -> T): List<T> {
        snapshots.clear()
        items.clear()
        // Keep the indexed counter for unbounded addon grids.
        if (grid.size > 9) return grid.countRecipeInputs().map { (item, amount) -> wrap(ExactChoice(item, amount)) }

        for (source in grid) {
            if (source == null || source.type.isAir) continue
            val index = snapshots.getOrPut(source) {
                val key = ItemWrapper.ingredient(source)
                // Compare detached items, never just their material or Slimefun ID.
                val existing = items.indexOf(key)
                if (existing >= 0) {
                    existing
                } else {
                    val next = items.size
                    items.add(key)
                    amounts[next] = 0
                    next
                }
            }
            amounts[index] += source.amount
        }
        return List(items.size) { wrap(ExactChoice(items[it], amounts[it])) }
    }
}

/**
 * A [RecipeLoader] that loads recipes from a [MultiBlockMachine].
 */
class SlimefunMultiblockRecipeLoader(
    machine: BaseFastMachine,
    private val id: String,
    enableRandomRecipes: Boolean = false,
) : RecipeLoader(machine, enableRandomRecipes) {

    override fun beforeLoad() {
        val mbm = SlimefunItem.getById(id)
        require(mbm is MultiBlockMachine) { "The item $id is not MultiBlockMachine." }

        val recipes = mbm.recipes
        require(recipes.size % 2 == 0) { "The multiblock machine $id has invalid recipe list." }

        val workbench = id == "ENHANCED_CRAFTING_TABLE" || id == "MAGIC_WORKBENCH" || id == "ARMOR_FORGE"
        val counter = GridInputs()
        for (i in recipes.indices step 2) {
            val input = if (workbench) counter.workbench(recipes[i]) else counter.count(recipes[i])
            val output = recipes[i + 1].toList()

            rawRecipes.add(RawRecipe(input, output))
        }
    }

}
