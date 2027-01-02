package net.guizhanss.fastmachines.core.recipes.loaders

import net.guizhanss.fastmachines.FastMachines
import net.guizhanss.fastmachines.core.recipes.RandomRecipe
import net.guizhanss.fastmachines.core.recipes.Recipe
import net.guizhanss.fastmachines.core.recipes.StandardRecipe
import net.guizhanss.fastmachines.core.recipes.choices.CraftingChoice
import net.guizhanss.fastmachines.core.recipes.choices.ExactChoice
import net.guizhanss.fastmachines.core.recipes.choices.MultipleChoice
import net.guizhanss.fastmachines.core.recipes.choices.RecipeChoice
import net.guizhanss.fastmachines.core.recipes.raw.RawRecipe
import net.guizhanss.fastmachines.implementation.items.machines.base.BaseFastMachine
import net.guizhanss.fastmachines.utils.items.isDisabled
import org.bukkit.inventory.ItemStack
import java.util.IdentityHashMap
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

    open fun load() = loadWith { beforeLoad() }

    protected fun loadWith(prepare: () -> Unit) {
        rawRecipes.clear()
        FastMachines.debugLazy { "Pre-processing recipes for ${machine.id}..." }
        prepare()
        FastMachines.debugLazy { "Loading recipes for ${machine.id}..." }
        if (enableRandomRecipes) {
            loadWithRandomRecipes()
        } else {
            loadRecipes()
        }
    }

    private fun loadWithRandomRecipes() {
        sortRecipes()
        rawRecipes.groupRandomInputs().forEach { recipes ->
            try {
                val inputs = recipes.first().inputs
                require(inputs.isNotEmpty()) { "A random recipe needs at least one ingredient" }
                val outputs = recipes.flatMap { it.output }.filter { !it.isDisabled() }
                if (outputs.isEmpty()) return@forEach

                FastMachines.debugLazy { "Processing random recipe: $inputs -> $outputs" }
                val recipe = when {
                    outputs.size == 1 -> StandardRecipe(inputs, outputs.first())
                    inputs.size == 1 -> RandomRecipe(inputs.first(), outputs)
                    else -> MultiInputRandomRecipe(inputs, outputs)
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

    private fun sortRecipes() {
        val labels = RegistrationLabels()
        rawRecipes.sortByInputKey { recipe -> recipe.inputs.sortedInputKey { it.registrationKey(labels) } }
        if (FastMachines.debugEnabled()) {
            FastMachines.debug("Sorted raw recipes:")
            rawRecipes.forEachIndexed { index, rawRecipe ->
                FastMachines.debugLazy { "  (${index + 1}/${rawRecipes.size}): $rawRecipe" }
            }
        }
    }
}

// Most repeated ingredients come from a nine-slot grid. Keep each quantity separate
// and render larger addon amounts directly without sizing a table from item data.
internal class RegistrationLabels {
    private val counts = arrayOfNulls<IdentityHashMap<Any, String>>(10)

    fun forAmount(amount: Int): IdentityHashMap<Any, String>? {
        if (amount !in 1..9) return null
        return counts[amount] ?: IdentityHashMap<Any, String>().also { counts[amount] = it }
    }
}

// These strings are only for sorting. Actual ingredient equality and consumption stay typed.
@JvmOverloads
internal fun RecipeChoice.registrationKey(labels: RegistrationLabels? = null): String = when (this) {
    is CraftingChoice -> exact.registrationKey(labels)
    is ExactChoice -> item.displayLabel(if (amount == 1) "x1" else "x$amount", labels?.forAmount(amount))
    is MultipleChoice -> choices.keys.uniformDisplayKey(amount)
    else -> choices.entries.displayKey()
}

// MultipleChoice has already validated that each alternative needs the same quantity.
// Sort the names before adding the suffix, including when one name prefixes another.
internal fun <T> Collection<T>.uniformDisplayKey(amount: Int): String {
    if (isEmpty()) return ""
    if (size == 1) return "${first()}x$amount"
    val keys = iterator()
    val suffix = "x$amount"
    var length = size * (suffix.length + 1) - 1
    val names = Array(size) { keys.next().toString().also { length += it.length } }
    names.sort()
    return buildString(length) {
        for (i in names.indices) {
            if (i != 0) append(',')
            append(names[i]).append(suffix)
        }
    }
}

// Cooking and single-ingredient recipes already have their final key. For larger grids,
// sort only the rendered values. The original slot order is needed by the consumption plan.
internal inline fun <T> List<T>.sortedInputKey(render: (T) -> String): String {
    when (size) {
        0 -> return ""
        1 -> return render(first())
        2 -> {
            val left = render(this[0])
            val right = render(this[1])
            return if (left <= right) "$left||$right" else "$right||$left"
        }
    }
    val entries = iterator()
    var length = 2 * (size - 1)
    val keys = Array(size) { render(entries.next()).also { length += it.length } }
    keys.sort()
    return buildString(length) {
        append(keys[0])
        for (i in 1 until keys.size) append("||").append(keys[i])
    }
}

internal fun <T> Collection<Map.Entry<T, Int>>.displayKey(): String {
    if (size == 1) return first().let { "${it.key}x${it.value}" }
    return map { it.key.toString() to it.value }
        .sortedWith(compareBy({ it.first }, { it.second }))
        .joinToString(",") { "${it.first}x${it.second}" }
}

// A display key can omit stock, nested contents or typed metadata. Group by actual
// choices and their multiplicities. Shapeless inputs can occur in any slot order.
internal fun List<RawRecipe>.groupRandomInputs(): Collection<List<RawRecipe>> =
    groupBy { recipe -> recipe.inputs.groupingBy { it }.eachCount() }.values

// Reuse single-input random selection and world checks. Consumption plans must
// see every ingredient, including repeated or overlapping choices.
private class MultiInputRandomRecipe(
    override val inputs: List<RecipeChoice>,
    outputs: List<ItemStack>,
) : Recipe by RandomRecipe(inputs.first(), outputs)

// Keys only live for this load. Equal inputs keep their registration order and duplicate outputs.
internal inline fun <T> MutableList<T>.sortByInputKey(key: (T) -> String): List<Pair<String, T>> {
    val ordered = mapTo(ArrayList(size)) { key(it) to it }
    ordered.sortBy { it.first }
    ordered.forEachIndexed { index, entry -> this[index] = entry.second }
    return ordered
}
