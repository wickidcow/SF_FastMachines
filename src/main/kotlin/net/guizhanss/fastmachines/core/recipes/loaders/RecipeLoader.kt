package net.guizhanss.fastmachines.core.recipes.loaders

import net.guizhanss.fastmachines.FastMachines
import net.guizhanss.fastmachines.core.recipes.RandomRecipe
import net.guizhanss.fastmachines.core.recipes.StandardRecipe
import net.guizhanss.fastmachines.core.recipes.raw.RawRecipe
import net.guizhanss.fastmachines.implementation.items.machines.base.BaseFastMachine
import net.guizhanss.fastmachines.utils.items.isDisabled
import java.util.logging.Level

/**
 * A [RecipeLoader] is responsible for loading recipes for a specific [BaseFastMachine].
 *
 * Check the subclasses of this class for different implementations.
 */
abstract class RecipeLoader(
    val machine: BaseFastMachine,
    val enableRandomRecipes: Boolean = false,
) {

    protected val rawRecipes: MutableList<RawRecipe> = mutableListOf()

    /**
     * Implementing classes should override this method to add recipes to [rawRecipes].
     */
    open fun beforeLoad() {
        // there is nothing here in default loader
    }

    open fun load() {
        rawRecipes.clear()
        FastMachines.debugLazy { "Pre-processing recipes for ${machine.id}..." }
        beforeLoad()
        FastMachines.debugLazy { "Loading recipes for ${machine.id}..." }
        if (enableRandomRecipes) {
            loadWithRandomRecipes()
        } else {
            loadRecipes()
        }
    }

    private fun loadWithRandomRecipes() {
        val groupedRecipes = sortRecipes().groupBy({ it.first }, { it.second })

        groupedRecipes.forEach { (inputKey, recipes) ->
            try {
                FastMachines.debug("===============")
                FastMachines.debugLazy { "Processing recipes with input key: $inputKey" }

                val input = recipes.first().inputs.first()
                val outputs = recipes.map { it.output }.flatten().filter { !it.isDisabled() }

                // all disabled, no recipe
                if (outputs.isEmpty()) {
                    return@forEach
                }

                FastMachines.debugLazy { "  - Input: $input" }
                FastMachines.debugLazy { "  - Outputs: $outputs" }

                val recipe = if (outputs.size > 1) {
                    RandomRecipe(input, outputs)
                } else {
                    StandardRecipe(listOf(input), outputs.first())
                }
                FastMachines.debugLazy { "  - Created recipe: $recipe" }
                machine.addRecipe(recipe)
            } catch (e: Exception) {
                FastMachines.log(
                    Level.SEVERE,
                    e,
                    """
                    An unexpected error has occurred while loading grouped recipes.
                    Please enable debug mode first and restart the server,
                    report this issue with FULL debug log only.
                    """.trimIndent().replace("\n", "")
                )
            }
        }
    }

    private fun loadRecipes() {
        sortRecipes()

        rawRecipes.forEachIndexed { index, rawRecipe ->
            try {

                FastMachines.debug("===============")
                FastMachines.debugLazy { "Processing raw recipe (${index + 1}/${rawRecipes.size}): $rawRecipe" }

                if (rawRecipe.output.size > 1) {
                    FastMachines.debug("  - Unexpected multiple outputs, skipping")
                    return@forEachIndexed
                }

                val outputItem = rawRecipe.output.first()

                // no need to load recipe if the output item is disabled
                if (outputItem.isDisabled()) {
                    FastMachines.debug("  - Output item is a disabled Slimefun item, skipping")
                    return@forEachIndexed
                }

                val recipe = StandardRecipe(rawRecipe.inputs, outputItem)
                FastMachines.debugLazy { "  - Created recipe: $recipe" }
                machine.addRecipe(recipe)
            } catch (e: Exception) {
                FastMachines.log(
                    Level.SEVERE,
                    e,
                    """
                    An unexpected error has occurred while loading recipes.
                    Please enable debug mode first and restart the server,
                    report this issue with FULL debug log only.
                    """.trimIndent().replace("\n", "")
                )
            }
        }
    }

    private fun sortRecipes(): List<Pair<String, RawRecipe>> {
        val ordered = rawRecipes.sortByInputKey { it.inputKey() }
        if (FastMachines.debugEnabled()) {
            FastMachines.debug("Sorted raw recipes:")
            rawRecipes.forEachIndexed { index, rawRecipe ->
                FastMachines.debugLazy { "  (${index + 1}/${rawRecipes.size}): $rawRecipe" }
            }
        }
        return ordered
    }

    private fun RawRecipe.inputKey(): String {
        val sortedInputChoices = inputs.map { choice ->
            choice.choices.entries
                .sortedWith(compareBy({ it.key.toString() }, { it.value }))
                .joinToString(",") { "${it.key}x${it.value}" }
        }.sorted()
        return sortedInputChoices.joinToString("||")
    }
}

// Keys only live for this load. Equal inputs keep their registration order and duplicate outputs.
internal inline fun <T> MutableList<T>.sortByInputKey(key: (T) -> String): List<Pair<String, T>> {
    val ordered = map { key(it) to it }.sortedBy { it.first }
    ordered.forEachIndexed { index, entry -> this[index] = entry.second }
    return ordered
}
