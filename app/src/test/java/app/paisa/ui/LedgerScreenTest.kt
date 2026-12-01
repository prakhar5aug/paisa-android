package app.paisa.ui

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.paisa.sms.SmsStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Assert.assertEquals
import app.paisa.data.PlanStore
import org.junit.Rule
import app.paisa.data.PaisaDb
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class LedgerScreenTest {

    @get:Rule val compose = createComposeRule()

    @Before fun freshDb() = PaisaDb.resetForTests()

    @Test fun allowButtonDoesNotCrash() {
        compose.setContent { LedgerScreen() }
        compose.onNodeWithText("Allow SMS access").performClick()
        compose.waitForIdle()
    }

    @Test fun showsParsedTransactionsAndReviewList() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
        val store = SmsStore.get(ctx)
        val now = System.currentTimeMillis()
        store.insert("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On 2026-10-04:20:57:43.Not You?", now)
        store.insert("AD-HDFCBK-S", "Something new from your bank worth Rs 10 today", now + 1)
        compose.setContent { LedgerScreen() }
        showAllDates()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Swiggy").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("HDFC card ··4321 · CARD").assertExists()
        compose.onNodeWithText("Food › Food delivery").assertExists()
        compose.onNodeWithText("Couldn't read (1)").performClick()
        compose.onNodeWithText("Something new from your bank worth Rs 10 today").assertExists()
    }

    @Test fun transfersArePairedAndRowsCanBeLeftOut() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
        val store = SmsStore.get(ctx)
        val now = System.currentTimeMillis()
        store.insert("AD-ICICIT-S", "ICICI Bank Acct XX111 debited with Rs 55,000.00 on 01-Nov-26 &amp; Acct XX7777 credited.IMPS:600000000002. Call 18002662 for dispute or SMS BLOCK 111 to 9215676766", now)
        store.insert("AD-SBIINB-S", "Dear Customer, INR 55,000.00 credited to your A/c No XX7777 on 01/11/2026 through IMPS with UTR 600000000002 by ASHA VERMA, INFO: TRANSFER-SBI", now + 1)
        store.insert("CP-EQUTAS-S", "INR 70.00 debited from Equitas-4444 via UPI -Ref:600000000005 to HAPPY Shakes on 30-10-26.Bal INR 11,522.19.Not U?SMS BLOCK UPI to 7045030000", now + 2)
        compose.setContent { LedgerScreen() }
        showAllDates()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Transfer · Moved to SBI ··7777").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Transfer · Moved from ICICI ··111").assertExists()
        // A small UPI to a person: suggested as Everyday UPI, waiting to be confirmed.
        compose.onNodeWithText("To confirm (1)").performClick()
        compose.onNodeWithText("Everyday UPI › Other · to confirm").assertExists()
        compose.onNodeWithText("HAPPY Shakes").performClick()
        compose.onNodeWithText("Leave out").performClick()
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("To confirm (0)").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun splitSpendAndLinkRepayment() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
        val store = SmsStore.get(ctx)
        val now = System.currentTimeMillis()
        store.insert("AD-HDFCBK-S", "Spent Rs.2100 On HDFC Bank Card 4321 At Swiggy On 2026-10-04:20:57:43.Not You?", now)
        store.insert("AD-SBIINB-S", "Dear Customer, INR 700.00 credited to your A/c No XX7777 on 06/10/2026 through IMPS with UTR 600000000009 by RAHUL KUMAR, INFO: TRANSFER-SBI", now + 1)
        compose.setContent { LedgerScreen() }
        showAllDates()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Swiggy").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Swiggy").performClick()
        compose.onNodeWithText("Split with others…").performScrollTo().performClick()
        compose.onAllNodesWithText("Name").onLast().performTextInput("Rahul")
        compose.onNodeWithText("Add person").performClick()
        compose.onAllNodesWithText("Name").onLast().performTextInput("Asha")
        compose.onNodeWithText("Your share: ₹700 · each other person ₹700").assertExists()
        compose.onAllNodesWithText("Save").onLast().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Food › Food delivery · your share ₹700").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Owed to you (₹1,400)").performClick()
        compose.onNodeWithText("Link").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Owed to you (₹700)").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Settled").assertExists()
    }

    @Test fun confirmPersonPaymentAndPickTwoLevelCategory() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
        val store = SmsStore.get(ctx)
        val now = System.currentTimeMillis()
        store.insert("CP-EQUTAS-S", "INR 60.00 debited from Equitas-4444 via UPI -Ref:600000000071 to KAPIL ARORA on 30-10-26.Bal INR 11,522.19.Not U?SMS BLOCK UPI to 7045030000", now)
        store.insert("CP-EQUTAS-S", "INR 1,200.00 debited from Equitas-4444 via UPI -Ref:600000000072 to UDIT KUMAR on 30-10-26.Bal INR 11,522.19.Not U?SMS BLOCK UPI to 7045030000", now + 1)
        compose.setContent { LedgerScreen() }
        showAllDates()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("To confirm (2)").fetchSemanticsNodes().isNotEmpty() }
        // One tap accepts the suggestion.
        compose.onNodeWithText("Confirm").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("To confirm (1)").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Everyday UPI › Other").assertExists()
        // The big one has no suggestion: pick a major, then a minor.
        compose.onNodeWithText("UDIT KUMAR").performClick()
        compose.onNodeWithText("Food").performScrollTo().performClick()
        compose.onNodeWithText("Dining out").performScrollTo().performClick()
        compose.onNodeWithText("Confirm").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Food › Dining out").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("Food › Dining out", PlanStore.get(ctx).notes().values.mapNotNull { it.category }.first { it.startsWith("Food") })
    }

    @Test fun passThroughCreditLinksItsOnwardPayment() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
        val store = SmsStore.get(ctx)
        val now = System.currentTimeMillis()
        store.insert("CP-EQUTAS-S", "INR 5,000.00 credited via UPI to Equitas A/c 4444 -Ref:600000000081 on 03-11-26 from RAHUL KUMAR S. Avl Bal is INR 12,242.19.", now)
        store.insert("AD-HDFCBK-S", "Spent Rs.4950 On HDFC Bank Card 4321 At MAKEMYTRIP On 2026-11-05:20:57:43.Not You?", now + 1)
        compose.setContent { LedgerScreen() }
        showAllDates()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("RAHUL KUMAR S").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("RAHUL KUMAR S").performClick()
        compose.onNodeWithText("Money I'm passing on to someone else").performClick()
        compose.onNodeWithText("−₹4,950 · MAKEMYTRIP · 5 Nov", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Holding for others (₹50)").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Pass-through · Passed on, from RAHUL KUMAR S").assertExists()
        compose.onNodeWithText("₹0 spent").assertExists()
    }

    @Test fun linkWithMarksAPaidForSomeoneSpend() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
        val store = SmsStore.get(ctx)
        val now = System.currentTimeMillis()
        store.insert("AD-HDFCBK-S", "Spent Rs.2000 On HDFC Bank Card 4321 At Swiggy On 2026-08-04:20:57:43.Not You?", now)
        store.insert("CP-EQUTAS-S", "INR 1,500.00 credited via UPI to Equitas A/c 4444 -Ref:600000000091 on 20-09-26 from AMIT V. Avl Bal is INR 12,242.19.", now + 1)
        compose.setContent { LedgerScreen() }
        showAllDates()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Swiggy").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Swiggy").performClick()
        compose.onNodeWithText("Link with…").performScrollTo().performClick()
        compose.onNodeWithText("Paid for someone").performClick()
        compose.onNodeWithText("+₹1,500 · AMIT V", substring = true).performClick()
        compose.onNodeWithText("Link").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Owed to you (₹500)").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Paid for others").assertExists()
        // The rest won't come back: close it and the ₹500 becomes the user's own spend.
        compose.onNodeWithText("Owed to you (₹500)").performClick()
        compose.onNodeWithText("₹500 left · 30+ days").assertExists()
        compose.onNodeWithText("Close", substring = true).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Owed to you (₹0)").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Closed").assertExists()
    }

    @Test fun moneyInCanBeMarkedSalaryForAlways() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
        val store = SmsStore.get(ctx)
        val now = System.currentTimeMillis()
        store.insert("AD-ICICIT-S", "ICICI Bank Account XX111 credited:Rs. 1,00,000.00 on 30-Oct-26. Info NEFT-HSBCN00000000001-ACMECO. Available Balance is Rs. 2,00,000.00.", now)
        store.insert("AD-ICICIT-S", "ICICI Bank Account XX111 credited:Rs. 1,00,000.00 on 30-Nov-26. Info NEFT-HSBCN00000000002-ACMECO. Available Balance is Rs. 3,00,000.00.", now + 1)
        compose.setContent { LedgerScreen() }
        showAllDates()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Money in · Other income", substring = true).fetchSemanticsNodes().size == 2 }
        compose.onAllNodesWithText("ACMECO")[0].performClick()
        compose.onNodeWithText("Salary").performScrollTo().performClick()
        compose.onNodeWithText("Always use this for money from ACMECO").performScrollTo().performClick()
        compose.onNodeWithText("Save").performClick()
        // The rule covers this month's credit and every later one.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Money in · Salary", substring = true).fetchSemanticsNodes().size == 2 }
        assertEquals("Income › Salary", PlanStore.get(ctx).rules()["MONEY IN · ACMECO"])
    }

    private fun showAllDates() {
        compose.waitUntil(5_000) { compose.onAllNodesWithText("This month ▾").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("This month ▾").performClick()
        compose.onNodeWithText("All dates").performClick()
    }

    @Test fun categoryFilterShowsOnlyThatCategory() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
        val store = SmsStore.get(ctx)
        val today = java.time.LocalDate.now()
        val now = System.currentTimeMillis()
        store.insert("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On $today:20:57:43.Not You?", now)
        store.insert("AD-HDFCBK-S", "Spent Rs.215 On HDFC Bank Card 4321 At Zepto On $today:21:57:43.Not You?", now + 1)
        compose.setContent { LedgerScreen() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Zepto").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("₹593 spent").assertExists()
        compose.onNodeWithText("All categories ▾").performClick()
        compose.onAllNodesWithText("Groceries").onLast().performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Swiggy").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("₹215 spent").assertExists()
    }

    @Test fun grantedScreenShowsCollector() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
        compose.setContent { LedgerScreen() }
        compose.onNodeWithText("Ledger").assertExists()
        compose.onNodeWithText("Scan").performClick()
        compose.waitForIdle()
    }
}
