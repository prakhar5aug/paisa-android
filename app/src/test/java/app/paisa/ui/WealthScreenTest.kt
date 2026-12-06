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
import app.paisa.data.AccountMode
import app.paisa.data.ManualAccount
import app.paisa.data.PaisaDb
import app.paisa.data.accountModes
import app.paisa.data.setAccountMode
import app.paisa.data.setDeleted
import app.paisa.data.setManualAccounts
import app.paisa.sms.Ledger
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

    @Test fun deletedRowsKeepTheBalanceAndAccountsCanBeSkippedRemovedOrAddedAhead() {
        val today = LocalDate.now()
        val d = today.format(java.time.format.DateTimeFormatter.ofPattern("dd-MM-yy"))
        SmsStore.get(ctx).insert(
            "CP-EQUTAS-S",
            "INR 5,000.00 credited via UPI to Equitas A/c 4444 -Ref:600000000081 on $d from RAHUL KUMAR S. Avl Bal is INR 12,242.00.",
            System.currentTimeMillis(),
        )
        val plan = PlanStore.get(ctx)
        val row = Ledger.build(ctx).rows.single()
        plan.setDeleted(row.key, true)
        val snap = Ledger.build(ctx)
        assertTrue(snap.rows.isEmpty())
        assertEquals(listOf(row.key), snap.hidden.map { it.key })

        // A deleted row is gone from the Ledger but the bank's live balance still counts.
        plan.setManualAccounts(listOf(
            ManualAccount("m1", "SBM", "9876", false, 1_000_00, today),
            ManualAccount("m2", "Equitas", "4444", false, 99_000_00, today), // its SMS has arrived, so it steps aside
        ))
        compose.setContent { WealthScreen() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Net worth").fetchSemanticsNodes().isNotEmpty() }
        // Net worth, and the same figure as the bank share under it.
        assertTrue(compose.onAllNodesWithText(rupeesRound((12_242 + 1_000) * 100L)).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("SBM a/c 9876").performScrollTo().assertExists()

        plan.setAccountMode(row.txn.accountKey, AccountMode.SKIP)
        assertEquals(AccountMode.SKIP, plan.accountModes()[row.txn.accountKey])
        plan.setAccountMode(row.txn.accountKey, AccountMode.REMOVE)
        assertTrue(Ledger.build(ctx).let { it.rows.isEmpty() && it.hidden.size == 1 })
        plan.setDeleted(row.key, false)
        assertTrue(Ledger.build(ctx).rows.isEmpty()) // still removed with its account
        plan.setAccountMode(row.txn.accountKey, AccountMode.COUNT)
        assertEquals(1, Ledger.build(ctx).rows.size)
        assertTrue(plan.accountModes().isEmpty())
    }

    @Test fun typedAccountMatchesItsSmsAccount() {
        val m = ManualAccount("m", "hdfc", "4321", true, null, LocalDate.now())
        assertTrue(matches("HDFC-CREDIT_CARD-4321", m))
        assertTrue(matches("HDFC-CREDIT_CARD-321", m))
        assertTrue(!matches("ICICI-CREDIT_CARD-4321", m))
        assertTrue(!matches("HDFC-CREDIT_CARD-NA", m))
    }
}
