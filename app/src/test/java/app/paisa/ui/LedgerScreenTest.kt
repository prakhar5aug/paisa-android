package app.paisa.ui

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.paisa.sms.SmsStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class LedgerScreenTest {

    @get:Rule val compose = createComposeRule()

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
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Swiggy").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("HDFC card ··4321 · CARD").assertExists()
        compose.onNodeWithText("Couldn't read (1)").performClick()
        compose.onNodeWithText("Something new from your bank worth Rs 10 today").assertExists()
    }

    @Test fun grantedScreenShowsCollector() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
        compose.setContent { LedgerScreen() }
        compose.onNodeWithText("Ledger").assertExists()
        compose.onNodeWithText("Scan inbox").performClick()
        compose.waitForIdle()
    }
}
