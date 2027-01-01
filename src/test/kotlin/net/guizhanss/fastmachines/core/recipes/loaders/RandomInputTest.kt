package net.guizhanss.fastmachines.core.recipes.loaders

import kotlin.test.Test
import kotlin.test.assertEquals
import net.guizhanss.fastmachines.core.items.ItemWrapper
import net.guizhanss.fastmachines.core.recipes.choices.RecipeChoice
import net.guizhanss.fastmachines.core.recipes.raw.RawRecipe
import org.bukkit.inventory.ItemStack

class RandomInputTest {
    private data class Ingredient(val stock: Long) : RecipeChoice {
        override val choices = emptyMap<ItemWrapper, Int>()
        override fun isValidItem(item: ItemStack) = error("Grouping must not run a matcher")
        override fun maxCraftableAmount(availableItems: Map<ItemWrapper, Int>) = error("Unexpected allocation")
        override fun toString() = "same display"
    }

    @Test
    fun `grouping preserves identities multiplicity and weights independent of slot order`() {
        val a = Ingredient(1)
        val b = Ingredient(2)
        fun raw(vararg inputs: RecipeChoice) = RawRecipe(inputs.toList(), emptyList())
        val one = raw(a)
        val other = raw(b)
        val pair = raw(a, b)
        val reversed = raw(b, a)
        val repeated = raw(a, b, a)
        val recipes = listOf(one, other, pair, repeated, reversed, one)

        assertEquals(
            listOf(listOf(one, one), listOf(other), listOf(pair, reversed), listOf(repeated)),
            recipes.groupRandomInputs().toList(),
        )
    }

    @Test
    fun `each alternative is rendered once while keeping numeric tie order`() {
        var calls = 0
        class Key(private val text: String) {
            override fun toString() = text.also { calls++ }
        }
        val alternatives = linkedMapOf(Key("b") to 1, Key("a") to 10, Key("a") to 2)
        assertEquals("ax2,ax10,bx1", alternatives.entries.displayKey())
        assertEquals(3, calls)
        assertEquals("cx4", mapOf(Key("c") to 4).entries.displayKey())
        assertEquals(4, calls)
    }

    @Test
    fun `uniform alternatives preserve prefix order ties delimiters and numeric amounts`() {
        class Key(private val label: String) {
            var renders = 0
            override fun toString() = label.also { renders++ }
        }

        val names = listOf("a", "a1", "a", "ax1,b", "a||c", "", "b", "ℕ🍵".repeat(128))
        for (n in 0..names.size) for (amount in listOf(1, 10, Int.MAX_VALUE)) {
            val choices = names.take(n).map(::Key).associateWith { amount }
            val previous = choices.entries.displayKey()
            assertEquals(previous, choices.keys.uniformDisplayKey(amount))
            assertEquals(List(n) { 2 }, choices.keys.map { it.renders })
        }
    }

    @Test
    fun `custom choices retain the existing display fallback without testing ingredients`() {
        val choice = Ingredient(581)
        assertEquals(choice.choices.entries.displayKey(), choice.registrationKey())
    }
}
