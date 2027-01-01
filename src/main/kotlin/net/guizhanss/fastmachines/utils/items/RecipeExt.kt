package net.guizhanss.fastmachines.utils.items

import net.guizhanss.fastmachines.core.items.ItemWrapper
import net.guizhanss.fastmachines.core.recipes.choices.ExactChoice
import net.guizhanss.fastmachines.core.recipes.choices.MultipleChoice
import net.guizhanss.fastmachines.core.recipes.choices.PredicateChoice
import org.bukkit.inventory.RecipeChoice as BukkitRecipeChoice

fun BukkitRecipeChoice.asFMRecipeChoice(amount: Int = 1) =
    when (this) {
        is BukkitRecipeChoice.MaterialChoice -> {
            val options = choices
            if (options.size == 1) {
                ExactChoice(ItemWrapper.ingredient(options.first()), amount)
            } else {
                MultipleChoice(options.associateBy({ ItemWrapper.of(it) }, { amount }))
            }
        }

        is BukkitRecipeChoice.ExactChoice -> {
            val options = choices
            if (options.size == 1) {
                ExactChoice(ItemWrapper.ingredient(options.first()), amount)
            } else {
                MultipleChoice(options.associateBy({ ItemWrapper.of(it) }, { amount }))
            }
        }

        else -> {
            // Modern Paper and addon registries may supply PredicateChoice or ItemTypeChoice.
            // Preserve their test(ItemStack) semantics; the example stack is not a matcher.
            PredicateChoice(this.clone(), amount)
        }
    }
