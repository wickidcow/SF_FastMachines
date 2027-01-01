package net.guizhanss.fastmachines.core.recipes

import java.util.EnumSet
import net.guizhanss.fastmachines.core.items.ItemWrapper
import net.guizhanss.fastmachines.core.recipes.choices.CraftingChoice
import net.guizhanss.fastmachines.core.recipes.choices.ExactChoice
import net.guizhanss.fastmachines.core.recipes.choices.RecipeChoice
import org.bukkit.Material
import org.bukkit.World

// For one preview refresh only. A missing material can rule out a built-in exact
// ingredient before world lookups. It can never establish a match. Addon predicates
// may accept items unrelated to their display stack, so keep their normal path.
internal fun List<Recipe>.matchingRecipes(inputs: Map<ItemWrapper, Int>, world: World): List<Recipe> {
    val materials = EnumSet.noneOf(Material::class.java)
    for (input in inputs.keys) materials.add(input.baseItem.type)

    return filter { recipe ->
        if (recipe is StandardRecipe || recipe is RandomRecipe) {
            val first = recipe.inputs.firstOrNull()
            val exact = when (first) {
                is ExactChoice -> first
                is CraftingChoice -> first.exact
                else -> null
            }
            if (exact != null && exact.item.baseItem.type !in materials) return@filter false
        }

        !recipe.isDisabledIn(world) && recipe.inputs.all { choice ->
            inputs.keys.any { choice.isValidItem(it.baseItem) }
        }
    }
}

/**
 * Calculates exact recipe consumption without allowing overlapping alternatives to count the
 * same inventory items twice.
 */
fun Recipe.createConsumptionPlan(
    availableItems: Map<ItemWrapper, Int>,
    crafts: Int,
): Map<ItemWrapper, Int>? {
    val requirements = createAllocationRequirements(availableItems.keys)
    return createAllocationPlan(availableItems, requirements, crafts)
}

fun Recipe.maxCraftableAmount(availableItems: Map<ItemWrapper, Int>): Int {
    val requirements = createAllocationRequirements(availableItems.keys)
    return maxAllocatableCrafts(availableItems, requirements)
}

private fun Recipe.createAllocationRequirements(
    availableItems: Set<ItemWrapper>,
): List<AllocationRequirement<ItemWrapper>> = inputs.map { choice ->
    AllocationRequirement(
        choices = availableItems.filterTo(mutableSetOf()) { choice.isValidItem(it.baseItem) },
        amount = choice.requiredAmount(),
    )
}

private fun RecipeChoice.requiredAmount(): Int {
    // Both forms use ExactChoice's validated positive count. Preserve validation
    // of mutable alternative maps and addon choices on every inventory check.
    if (this is ExactChoice) return amount
    if (this is CraftingChoice) return exact.amount
    val amounts = choices.values.distinct()
    require(amounts.size == 1 && amounts.first() > 0) {
        "Recipe alternatives must all have one positive required amount: $this"
    }
    return amounts.first()
}
