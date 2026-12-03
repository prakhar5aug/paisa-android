package app.paisa.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class SheetMergeTest {

    private fun row(key: String, amount: String = "250.00", minor: String = "Dining out", major: String = "Food", prev: String? = null) =
        SheetMerge.Row(
            key = key, date = "2026-11-02", account = "Travel card ··9012", description = "SUNRISE RESTAURANT",
            amount = BigDecimal(amount), category = CategoryTree.path(major, minor), minor = minor, major = major, confirmed = true,
            full = "", person = "", owed = "", holding = "", link = "", dir = "debit", owner = "Aarav", bal = "", limit = "",
            prev = prev, pair = "",
        )

    @Test fun emptySheetGetsHeadersAndRows() {
        val r = SheetMerge.merge(emptyList(), emptyList(), listOf(row("a"), row("b")), emptyList())
        assertTrue(r.headChanged)
        assertEquals(SheetMerge.HEADERS, r.head)
        assertEquals(2, r.added)
        val line = r.appends.first()
        assertEquals("Dining out", line[r.head.indexOf("Category")])
        assertEquals("Food", line[r.head.indexOf("Major")])
        assertEquals(null, line[r.head.indexOf("Person")])
    }

    @Test fun unchangedRowIsNotRewritten() {
        val first = SheetMerge.merge(emptyList(), emptyList(), listOf(row("a")), emptyList())
        // Read back from the sheet: numbers come back without trailing zeros.
        val back = first.appends.map { l -> l.map { if (it is BigDecimal) BigDecimal("250") else it } }
        val r = SheetMerge.merge(first.head, back, listOf(row("a", prev = "Food › Dining out")), emptyList())
        assertEquals(0, r.updated)
        assertEquals(0, r.added)
        assertTrue(!r.headChanged)
    }

    @Test fun categoryEditedInSheetComesBack() {
        val first = SheetMerge.merge(emptyList(), emptyList(), listOf(row("a")), emptyList())
        val line = first.appends.single().toMutableList()
        line[first.head.indexOf("Category")] = "Food delivery"
        val r = SheetMerge.merge(first.head, listOf(line), listOf(row("a", prev = "Food › Dining out")), emptyList())
        assertEquals(mapOf("a" to "Food › Food delivery"), r.changed)
        // The typed category stays in the sheet.
        assertTrue(r.updates.isEmpty() || r.updates.values.single()[first.head.indexOf("Category")] == "Food delivery")
    }

    @Test fun removedRowsAreDeletedHighestFirst() {
        val first = SheetMerge.merge(emptyList(), emptyList(), listOf(row("a"), row("b"), row("c")), emptyList())
        val r = SheetMerge.merge(first.head, first.appends, emptyList(), listOf("a", "c"))
        assertEquals(listOf(2, 0), r.deletes)
    }

    @Test fun categoriesTabWithoutMajorAsksForSeed() {
        val seed = CategoryTree.builtInDefs
        val c = SheetMerge.categories(listOf(listOf("Category", "Paid from")), seed, SheetMerge.HEADERS, emptyList())
        assertTrue(c.seedWanted)
        assertEquals(seed, c.list)
    }

    @Test fun categoriesTabIsRead() {
        val tab = listOf(listOf("Minor", "Major", "Paid from"), listOf("Rent", "Home & Maintenance", "Joint"), listOf("", "x", ""))
        val c = SheetMerge.categories(tab, CategoryTree.builtInDefs, SheetMerge.HEADERS, emptyList())
        assertEquals(listOf(CategoryDef("Rent", "Joint", "Home & Maintenance")), c.list)
        assertTrue(!c.seedWanted)
    }
}
