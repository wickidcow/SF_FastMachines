package net.guizhanss.fastmachines.core.recipes.loaders

import java.util.function.Supplier
import net.guizhanss.fastmachines.implementation.items.machines.base.BaseFastMachine
import net.guizhanss.fastmachines.implementation.items.machines.vanilla.FastCraftingTable
import net.guizhanss.fastmachines.implementation.items.machines.vanilla.FastFurnace
import org.bukkit.inventory.CookingRecipe
import org.bukkit.inventory.Recipe
import org.bukkit.inventory.ShapedRecipe
import org.bukkit.inventory.ShapelessRecipe

/** Local to one registry event. Only the two built-in vanilla machines can share a registry pass. */
internal class VanillaRecipeBatch(private val source: Supplier<Iterator<Recipe>>) {
    private var snapshot: List<Recipe>? = null

    fun load(machine: BaseFastMachine) {
        // Release before invoking any getter or loader. A failure or custom loader breaks the batch.
        val previous = snapshot
        snapshot = null
        val loader = machine.recipeLoader
        val vanilla = when {
            machine is FastCraftingTable && loader is MultipleLoader -> loader.vanillaLoaders
            machine is FastFurnace && loader is VanillaRecipeLoader<*> -> listOf(loader)
            else -> null
        }
        if (vanilla == null) {
            loader.load()
            return
        }
        val recipes = previous ?: source.get().asSequence().filter {
            it is ShapedRecipe || it is ShapelessRecipe || it is CookingRecipe<*>
        }.toList()
        for (part in vanilla) part.loadFrom(recipes)
        snapshot = recipes
    }
}
