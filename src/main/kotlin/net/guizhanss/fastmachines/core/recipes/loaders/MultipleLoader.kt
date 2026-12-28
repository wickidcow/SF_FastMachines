package net.guizhanss.fastmachines.core.recipes.loaders

import net.guizhanss.fastmachines.implementation.items.machines.base.BaseFastMachine
import org.bukkit.Bukkit

/**
 * A [RecipeLoader] that loads recipes from multiple [RecipeLoader]s.
 */
class MultipleLoader(
    machine: BaseFastMachine,
    vararg loaders: RecipeLoader,
) : RecipeLoader(machine) {

    private val loaders = loaders.toList()

    override fun load() {
        // The crafting table loads shaped recipes before shapeless ones. Asking Paper for another
        // iterator converts the entire native registry again. Keep each loader's own sort and error handling.
        val vanilla = loaders.filterIsInstance<VanillaRecipeLoader<*>>()
        if (vanilla.size > 1 && vanilla.size == loaders.size) {
            val recipes = Bukkit.getServer().recipeIterator().asSequence()
                .filter { recipe -> vanilla.any { it.accepts(recipe) } }
                .toList()
            for (loader in vanilla) loader.loadFrom(recipes)
        } else {
            // Custom loaders may add recipes. They must see a fresh registry in their original order.
            for (loader in loaders) loader.load()
        }
    }
}
