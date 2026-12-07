package app.paisa.budget

import app.paisa.parser.Direction
import app.paisa.parser.Instrument
import app.paisa.parser.SmsTxn
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class SplitTest {

    private fun at(f: Split.Fill, line: String) = f.budgets.first { it.major == line }.paise

    @Test fun presetsAddUpTo50_30_20() {
        val byBucket = Split.PRESETS.filter { it.line != Split.RENT }.groupBy { it.bucket }.mapValues { (_, v) -> v.sumOf { it.pct } }
        assertEquals(50.0, byBucket.getValue(Bucket.NEEDS), 0.01)
        assertEquals(30.0, byBucket.getValue(Bucket.WANTS), 0.01)
        assertEquals(20.0, byBucket.getValue(Bucket.SAVINGS), 0.01)
    }

    @Test fun fillTheRestKeepsNeedsAndSavingsAndWantsTakeTheRest() {
        // The plan's own check: ₹2,66,981 with the EMI locked at ₹1,08,632.
        val f = Split.fill(2_66_981_00, Split.PRESETS, listOf(Budget(Split.EMI, 1_08_632_00)))
        assertEquals(9_100_00L, at(f, "Groceries"))
        assertEquals(53_400_00L, at(f, "Investments"))
        assertEquals(24_200_00L, at(f, "Luxury/Travel"))
        assertEquals(1_08_632_00L, at(f, Split.EMI))
        assertEquals(null, f.budgets.firstOrNull { it.major == Split.RENT }) // the EMI is the housing line
        assertEquals(0L, f.fromSavingsPaise)
        assertEquals(0L, f.deficitPaise)
        val bucket = Split.PRESETS.associate { it.line to it.bucket }
        val pct = f.budgets.groupBy { bucket.getValue(it.major) }.mapValues { (_, v) -> Math.round(v.sumOf { it.paise } * 100.0 / 2_66_981_00) }
        assertEquals(mapOf(Bucket.NEEDS to 61L, Bucket.WANTS to 19L, Bucket.SAVINGS to 20L), pct)
    }

    @Test fun resetAllGivesEveryLineItsShareAndHousingToOneLine() {
        val f = Split.fill(1_00_000_00, Split.PRESETS, emptyList(), housing = Split.RENT)
        assertEquals(29_700_00L, at(f, Split.RENT))
        assertEquals(null, f.budgets.firstOrNull { it.major == Split.EMI })
        assertEquals(14_300_00L, at(f, "Luxury/Travel"))
        assertEquals(1_00_000_00L, f.budgets.sumOf { it.paise })
    }

    @Test fun aShortfallComesFromSavingsThenShowsAsADeficit() {
        // ₹1,50,000 with the EMI at ₹1,08,632: other needs ₹30,450, so ₹1,39,082 before savings.
        val f = Split.fill(1_50_000_00, Split.PRESETS, listOf(Budget(Split.EMI, 1_08_632_00)))
        assertEquals(10_900_00L, at(f, "Investments")) // 30,000 less the 19,082 gap
        assertEquals(19_100_00L, f.fromSavingsPaise)
        assertEquals(0L, f.deficitPaise)
        assertEquals(null, f.budgets.firstOrNull { it.major == "Food" })
        val g = Split.fill(1_20_000_00, Split.PRESETS, listOf(Budget(Split.EMI, 1_08_632_00)))
        assertEquals(null, g.budgets.firstOrNull { it.major == "Investments" })
        assertEquals(24_000_00L, g.fromSavingsPaise)
        assertEquals(13_000_00L, g.deficitPaise) // 1,08,632 + 24,360 needs − 1,20,000 = 12,992
    }

    @Test fun lockedWantsAndOtherLinesStay() {
        val f = Split.fill(1_00_000_00, Split.PRESETS, listOf(Budget("Food", 10_000_00), Budget("Pets", 2_000_00)))
        assertEquals(10_000_00L, at(f, "Food"))
        assertEquals(2_000_00L, at(f, "Pets"))
        assertEquals(1_00_000_00.0, f.budgets.sumOf { it.paise }.toDouble(), 500_00.0) // still adds to the income, give or take rounding
    }

    @Test fun spendsFallIntoBucketsByLineThenMinorThenMajor() {
        val buckets = Split.PRESETS.associate { it.line to it.bucket } + Split.MINOR_BUCKETS
        assertEquals(Bucket.WANTS, Split.bucketOf("Health › Fitness & sports", buckets))
        assertEquals(Bucket.NEEDS, Split.bucketOf("Health › Medicines", buckets))
        assertEquals(Bucket.NEEDS, Split.bucketOf("Home & Maintenance › Rent", buckets))
        assertEquals(null, Split.bucketOf("Pets › Food", buckets))
        var n = 0
        fun spend(cat: String, rupees: Long) = SmsTxn("HDFC", Instrument.CREDIT_CARD, "4321", LocalDate.of(2026, 11, 3), Direction.DEBIT, rupees * 100, reference = "r${n++}")
            .let { Classified(Entry(it.dedupeKey(), it), RowKind.SPEND, cat, null, null, null, false) }
        val lines = Split.buckets(
            listOf(spend("Health › Fitness & sports", 500), spend("Groceries › Quick commerce", 300), spend("Investments › Stocks", 1000)),
            listOf(Budget("Groceries", 5000_00), Budget("Insurance", 12000_00, yearly = true), Budget("Food", 2000_00)),
            buckets, YearMonth.of(2026, 11),
        )
        assertEquals(listOf(6000_00L, 2000_00L, 0L), lines.map { it.plannedPaise })
        assertEquals(listOf(300_00L, 500_00L, 1000_00L), lines.map { it.spentPaise })
    }
}
