package net.guizhanss.fastmachines.utils

import net.guizhanss.fastmachines.core.items.ItemWrapper
import net.guizhanss.fastmachines.core.recipes.choices.ExactChoice
import net.guizhanss.fastmachines.core.recipes.choices.MultipleChoice
import net.guizhanss.fastmachines.core.recipes.choices.RecipeChoice

/** Consolidates repeated exact ingredients and repeated alternative groups. */
fun List<RecipeChoice>.consolidate(): List<RecipeChoice> {
    // Sum requirements in first-seen order. Keep exact items, alternative sets and
    // custom predicates separate, even if they have the same display item.
    val exact = LinkedHashMap<ItemWrapper, Int>()
    val alternatives = LinkedHashMap<Set<ItemWrapper>, Int>()
    val predicates = ArrayList<RecipeChoice>()
    for (choice in this) {
        when (choice) {
            is ExactChoice -> exact.merge(choice.item, choice.amount, Int::plus)
            is MultipleChoice -> alternatives.merge(choice.choices.keys.toSet(), choice.amount, Int::plus)
            else -> predicates.add(choice)
        }
    }

    val merged = ArrayList<RecipeChoice>(exact.size + alternatives.size + predicates.size)
    for ((item, total) in exact) {
        // A low-stack-size item may still require more than one inventory slot.
        val limit = item.baseItem.maxStackSize.coerceAtLeast(1)
        var remaining = total
        while (remaining > 0) {
            val amount = minOf(remaining, limit)
            merged.add(ExactChoice(item, amount))
            remaining -= amount
        }
    }
    for ((items, amount) in alternatives) {
        merged.add(MultipleChoice(items.associateWith { amount }))
    }
    merged.addAll(predicates)
    return merged
}
