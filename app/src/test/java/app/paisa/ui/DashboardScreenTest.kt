package app.paisa.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.paisa.budget.Budget
import app.paisa.data.PaisaDb
import app.paisa.data.PlanStore
import app.paisa.data.lockedLines
import app.paisa.data.setPlanIncome
import app.paisa.sms.SmsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class DashboardScreenTest {

    @get:Rule val compose = createComposeRule()

    @Before fun freshDb() = PaisaDb.resetForTests()

    // The jump is app-wide state: leave none behind for the Ledger tests.
    @After fun noJump() { LedgerJump.pending = null }

    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    @Test fun budgetsAreKeptInTheApp() {
        val plan = PlanStore.get(ctx)
        plan.setBudgets(listOf(Budget("Food", 8000_00), Budget("Insurance", 24000_00, yearly = true), Budget("Shopping", 0)))
        assertEquals(listOf(Budget("Food", 8000_00), Budget("Insurance", 24000_00, yearly = true)), plan.budgets())
    }

    @Test fun showsMoneyOutBudgetAndMatrixAndOpensTheLedger() {
        val today = LocalDate.now()
        SmsStore.get(ctx).insert("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On $today:20:57:43.Not You?", System.currentTimeMillis())
        PlanStore.get(ctx).setBudgets(listOf(Budget("Food", 1000_00)))
        var opened = false
        compose.setContent { DashboardScreen(onOpenLedger = { opened = true }) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("▸ Food").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("₹622 left").assertExists()
        compose.onNodeWithText("▸ Food").performScrollTo().performClick()
        compose.onNodeWithText("Food delivery", substring = true).assertExists()
        compose.onNodeWithText("Spent in", substring = true).performScrollTo().performClick()
        assertTrue(opened)
        assertEquals(CategoryFilter.Spends, LedgerJump.pending?.second)
    }

    @Test fun startsWithStarterBudgetsUntilTheUserSavesTheirOwn() {
        val today = LocalDate.now()
        SmsStore.get(ctx).insert("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On $today:20:57:43.Not You?", System.currentTimeMillis())
        compose.setContent { DashboardScreen(onOpenLedger = {}) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("starter budgets", substring = true).fetchSemanticsNodes().isNotEmpty() }
        // Food gets its 2.9% of ₹1,00,000 until an income is set or a salary SMS is seen.
        compose.onNodeWithText(rupeesRound(2522_00) + " left").performScrollTo().assertExists()
    }

    @Test fun fillTheRestKeepsWhatWasTypedAndSplitsTheRest() {
        val plan = PlanStore.get(ctx)
        plan.setBudgets(listOf(Budget("Loans & EMI", 1_08_632_00)))
        plan.setPlanIncome(2_66_981_00)
        assertEquals(setOf("Loans & EMI"), plan.lockedLines()) // saved before locks existed: typed by hand
        compose.setContent { DashboardScreen(onOpenLedger = {}) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Fill the rest").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Fill the rest").performScrollTo().performClick()
        compose.waitUntil(5_000) { plan.budgets().size > 1 }
        val b = plan.budgets().associate { it.major to it.paise }
        assertEquals(1_08_632_00L, b["Loans & EMI"])
        assertEquals(9_100_00L, b["Groceries"])
        assertEquals(53_400_00L, b["Investments"])
        assertEquals(24_200_00L, b["Luxury/Travel"])
        assertEquals(setOf("Loans & EMI"), plan.lockedLines())
    }
}
