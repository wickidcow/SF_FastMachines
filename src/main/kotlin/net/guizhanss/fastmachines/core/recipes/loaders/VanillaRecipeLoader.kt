@file:Suppress("UNCHECKED_CAST")

package net.guizhanss.fastmachines.core.recipes.loaders

import net.guizhanss.fastmachines.FastMachines
import net.guizhanss.fastmachines.core.recipes.choices.RecipeChoice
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
        val shaped = ShapedInputs()
        for (recipe in iterator) {
            if (accepts(recipe)) {
                try {
                    registerRecipe(recipe as T, shaped)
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

    private fun registerRecipe(recipe: T, shaped: ShapedInputs) {
        when (recipe) {
            is ShapedRecipe -> {
                val ingredients = shaped.count(recipe)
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

// A normal grid has at most nine slots. Look up choices in first-seen order without hashing
// every native component in ExactChoice. Only the scratch space lives across recipes.
internal class ShapedInputs {
    private val keys = ArrayList<BukkitRecipeChoice>(9)
    private var counts = IntArray(9)

    fun count(recipe: ShapedRecipe): List<RecipeChoice> {
        keys.clear()
        // Paper clones the complete map on each read.
        val choices = recipe.choiceMap
        for (row in recipe.shape) {
            for (symbol in row) {
                if (symbol.isWhitespace()) continue
                val choice = choices[symbol] ?: continue
                val key = when (choice) {
                    is BukkitRecipeChoice.MaterialChoice, is BukkitRecipeChoice.ExactChoice -> choice
                    // An addon predicate may compare by identity. Give each slot its own instance.
                    else -> choice.clone()
                }
                val index = keys.indexOf(key)
                if (index >= 0) {
                    counts[index]++
                } else {
                    if (keys.size == counts.size) counts = counts.copyOf(counts.size * 2)
                    counts[keys.size] = 1
                    keys.add(key)
                }
            }
        }
        return List(keys.size) { keys[it].asFMRecipeChoice(counts[it]) }
    }
}
