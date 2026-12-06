package app.paisa.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.paisa.budget.Asset
import app.paisa.budget.AssetKind
import app.paisa.budget.Insights
import app.paisa.budget.Loan
import app.paisa.data.PaisaDb
import app.paisa.data.PlanStore
import app.paisa.data.assets
import app.paisa.data.loans
import app.paisa.data.policies
import app.paisa.data.sensitivity
import app.paisa.data.setAssets
import app.paisa.data.setLoans
import app.paisa.data.setPolicies
import app.paisa.data.setSensitivity
import app.paisa.sms.SmsStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class WealthScreenTest {

    @get:Rule val compose = createComposeRule()

    @Before fun freshDb() = PaisaDb.resetForTests()
    @After fun noJump() { LedgerJump.pending = null }

    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    @Test fun typedEntriesAreKeptInTheApp() {
        val plan = PlanStore.get(ctx)
        val today = LocalDate.of(2026, 12, 5)
        val epf = Asset("e", AssetKind.EPF, "My EPF", 5_00_000_00, today, monthlyPaise = 12_000_00)
        val home = Asset("h", AssetKind.PROPERTY, "Home", 80_00_000_00, today, growthPct = 4.5, loanId = "l")
        val loan = Loan("l", "Home loan", 40_00_000_00, 45_000_00, 8.5, today)
        val policy = Insights.Policy("Health", 24_000_00, 3)
        plan.setAssets(listOf(epf, home)); plan.setLoans(listOf(loan)); plan.setPolicies(listOf(policy))
        plan.setSensitivity(Insights.Sensitivity.STRICT)
        assertEquals(listOf(epf, home), plan.assets())
        assertEquals(listOf(loan), plan.loans())
        assertEquals(listOf(policy), plan.policies())
        assertEquals(Insights.Sensitivity.STRICT, plan.sensitivity())
    }

    @Test fun netWorthAddsBankBalanceAndTypedAssetsLessLoans() {
        val today = LocalDate.now()
        val d = today.format(java.time.format.DateTimeFormatter.ofPattern("dd-MM-yy"))
        SmsStore.get(ctx).insert(
            "CP-EQUTAS-S",
            "INR 5,000.00 credited via UPI to Equitas A/c 4444 -Ref:600000000081 on $d from RAHUL KUMAR S. Avl Bal is INR 12,242.00.",
            System.currentTimeMillis(),
        )
        val plan = PlanStore.get(ctx)
        plan.setAssets(listOf(Asset("e", AssetKind.EPF, "My EPF", 2_00_000_00, today, monthlyPaise = 10_000_00)))
        plan.setLoans(listOf(Loan("c", "Car loan", 50_000_00, 10_000_00, 9.0, today)))
        compose.setContent { WealthScreen() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Net worth").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("My EPF · EPF").performScrollTo().assertExists()
        compose.onNodeWithText("Car loan").performScrollTo().assertExists()
        assertTrue(compose.onAllNodesWithText(rupeesRound(12_242_00)).fetchSemanticsNodes().isNotEmpty()) // the Equitas balance from SMS
        compose.onNodeWithText(rupeesRound((12_242 + 2_00_000 - 50_000) * 100L)).assertExists() // net worth
    }
}
