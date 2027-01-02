package net.guizhanss.fastmachines.core.recipes.loaders

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import net.guizhanss.fastmachines.FastMachines
import net.guizhanss.fastmachines.implementation.items.machines.base.chargeAfterCrafts
import net.guizhanss.fastmachines.implementation.items.machines.base.limitCraftsByEnergy

class RecipeLoadingTest {
    @Test
    fun `sort labels are local to one load and one quantity`() {
        val first = RegistrationLabels()
        val item = Any()
        val one = requireNotNull(first.forAmount(1))
        one[item] = "x1"
        assertSame(one, first.forAmount(1))
        assertTrue(requireNotNull(first.forAmount(9)).isEmpty())
        assertTrue(requireNotNull(RegistrationLabels().forAmount(1)).isEmpty())
        assertNull(first.forAmount(10))
        assertNull(first.forAmount(Int.MAX_VALUE))
    }

    @Test
    fun `input keys match the previous ordering without changing or rerendering slots`() {
        val examples = listOf("ax2", "ax10", "bx1", "", "a||b", "ax2", "ax2,bx1", "c", "b", "ℕ🍵".repeat(128))
        for (size in 0..examples.size) {
            for (sample in listOf(examples.take(size), examples.take(size).reversed(), List(size) { "ax2" })) {
                val slots = sample.toMutableList()
                var calls = 0
                val result = slots.sortedInputKey { value ->
                    calls++
                    value
                }
                assertEquals(sample.sorted().joinToString("||"), result)
                assertEquals(size, calls)
                assertEquals(sample, slots)
            }
        }
    }

    @Test
    fun `disabled diagnostics never render recipe contents before initialization`() {
        assertFalse(FastMachines.debugEnabled())
        FastMachines.debugLazy { error("disabled debug attempted to render an item") }
        FastMachines.debug("legacy string entry point")
    }

    @Test
    fun `one key per input keeps stable ties and duplicate output weights`() {
        val raw = mutableListOf("b1", "a2", "b2", "a1", "b2")
        val expected = raw.sortedBy { it.take(1) }
        var calls = 0
        val ordered = raw.sortByInputKey {
            calls++
            it.take(1)
        }
        val grouped = ordered.groupBy({ it.first }, { it.second })
        assertEquals(raw.size, calls)
        assertEquals(expected, raw)
        assertEquals(listOf("a", "b"), grouped.keys.toList())
        assertEquals(listOf("a2", "a1"), grouped["a"])
        assertEquals(listOf("b1", "b2", "b2"), grouped["b"])
    }

    @Test
    fun `only the approved craft count is debited without narrowing a large balance`() {
        val charge = 6_000_000_007L
        val cost = 2_000_000_000
        val crafts = limitCraftsByEnergy(64, charge, cost)
        assertEquals(3, crafts)
        assertEquals(7L, chargeAfterCrafts(charge, crafts, cost))
        assertEquals(4_000_000_007L, chargeAfterCrafts(charge, 1, cost))
        assertEquals(64, limitCraftsByEnergy(64, Long.MAX_VALUE, 1))
        assertEquals(0, limitCraftsByEnergy(64, -1L, 1))
        assertEquals(0, limitCraftsByEnergy(64, 9L, 10))
        assertEquals(9, limitCraftsByEnergy(9, 0L, 0))
    }
}
