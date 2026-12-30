@file:Suppress("UNCHECKED_CAST")

package net.guizhanss.fastmachines.core.recipes.loaders

import net.guizhanss.fastmachines.FastMachines
import net.guizhanss.fastmachines.core.recipes.raw.RawRecipe
import net.guizhanss.fastmachines.implementation.items.machines.base.BaseFastMachine
import net.guizhanss.fastmachines.utils.consolidate
import net.guizhanss.fastmachines.utils.items.asFMRecipeChoice
import org.bukkit.Bukkit
import org.bukkit.Keyed
import org.bukkit.inventory.CookingRecipe
import org.bukkit.inventory.Recipe
import org.bukkit.inventory.ShapedRecipe
import org.bukkit.inventory.ShapelessRecipe
import java.util.logging.Level
import org.bukkit.inventory.RecipeChoice as BukkitRecipeChoice

/**
 * A [RecipeLoader] that loads recipes from vanilla registry.
 */
class VanillaRecipeLoader<T : Recipe>(
    machine: BaseFastMachine,
    private val recipeClass: Class<T>,
    enableRandomRecipes: Boolean = false,
) : RecipeLoader(machine, enableRandomRecipes) {

    override fun beforeLoad() = collect(Bukkit.getServer().recipeIterator())

    internal fun loadFrom(recipes: List<Recipe>) = loadWith { collect(recipes.iterator()) }

    internal fun accepts(recipe: Recipe) = recipeClass.isInstance(recipe)

    private fun collect(iterator: Iterator<Recipe>) {
        for (recipe in iterator) {
            if (accepts(recipe)) {
                try {
                    registerRecipe(recipe as T)
                } catch (e: Exception) {
                    // A malformed or unsupported addon recipe must not prevent every other
                    // vanilla/ItemsAdder recipe from loading into this machine.
                    val recipeId = (recipe as? Keyed)?.key?.toString() ?: recipe.javaClass.name
                    FastMachines.log(
                        Level.WARNING,
                        e,
                        "Skipping recipe $recipeId for ${machine.id}; other recipes will still load."
                    )
                }
            }
        }
    }

    private fun registerRecipe(recipe: T) {
        when (recipe) {
            is ShapedRecipe -> {
                val ingredients = countShapedInputs(recipe).map { (choice, amount) ->
                    choice.asFMRecipeChoice(amount)
                }
                rawRecipes.add(RawRecipe(ingredients, listOf(recipe.result.clone())))
            }

            is ShapelessRecipe -> {
                val slots = recipe.choiceList.map { it.asFMRecipeChoice() }
                // Every vanilla slot starts with amount one. A single slot needs no grouping or splitting.
                val ingredients = if (slots.size == 1) slots else slots.consolidate()
                rawRecipes.add(RawRecipe(ingredients, listOf(recipe.result.clone())))
            }

            is CookingRecipe<*> -> {
                rawRecipes.add(RawRecipe(listOf(recipe.inputChoice.asFMRecipeChoice()), listOf(recipe.result.clone())))
            }
        }
    }
}

// Paper clones the entire map on every read. Share one defensive copy for the grid.
// Keep a separate instance per slot for addon predicates that compare by identity.
internal fun countShapedInputs(recipe: ShapedRecipe): Map<BukkitRecipeChoice, Int> {
    val choices = recipe.choiceMap
    val shape = recipe.shape
    val custom = choices.values.any { choice ->
        choice != null && choice !is BukkitRecipeChoice.MaterialChoice && choice !is BukkitRecipeChoice.ExactChoice
    }
    if (custom) {
        val counts = linkedMapOf<BukkitRecipeChoice, Int>()
        for (row in shape) for (symbol in row) {
            if (symbol.isWhitespace()) continue
            val choice = choices[symbol] ?: continue
            val key = when (choice) {
                is BukkitRecipeChoice.MaterialChoice, is BukkitRecipeChoice.ExactChoice -> choice
                else -> choice.clone()
            }
            counts.merge(key, 1, Int::plus)
        }
        return counts
    }

    // Count repeated symbols before touching potentially large component hashes.
    // Distinct symbols may still describe equal choices. Merge those in first-seen order.
    val symbols = linkedMapOf<Char, Int>()
    for (row in shape) for (symbol in row) {
        if (!symbol.isWhitespace()) symbols.merge(symbol, 1, Int::plus)
    }
    if (symbols.size == 1) {
        val (symbol, amount) = symbols.entries.first()
        val choice = choices[symbol] ?: return emptyMap()
        return mapOf(choice to amount)
    }
    val counts = linkedMapOf<BukkitRecipeChoice, Int>()
    for ((symbol, amount) in symbols) {
        val choice = choices[symbol] ?: continue
        counts.merge(choice, amount, Int::plus)
    }
    return counts
}
