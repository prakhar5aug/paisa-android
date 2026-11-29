package app.paisa.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.paisa.budget.BudgetLine
import app.paisa.data.PaisaDb
import app.paisa.data.PlanStore
import app.paisa.sms.SmsStore
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BudgetScreenTest {

    @get:Rule val compose = createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()

    @Before fun freshDb() = PaisaDb.resetForTests()

    @Test fun emptyBudgetOffersSetup() {
        compose.setContent { BudgetScreen() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Add budget line").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Paste plan").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Budget, Food, 5000, Equitas\nYearly, Car insurance, 24000, August")
        compose.onNodeWithText("Add").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Food").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("Car insurance"), PlanStore.get(ctx).bills().map { it.name })
        assertEquals(8, PlanStore.get(ctx).bills().single().dueMonth)
    }

    @Test fun showsSpendAgainstBudget() {
        PlanStore.get(ctx).saveLine(BudgetLine("Food", 5_000_00, "Equitas"))
        val today = LocalDate.now()
        SmsStore.get(ctx).insert("AD-HDFCBK-S", "Spent Rs.378 On HDFC Bank Card 4321 At Swiggy On $today:20:57:43.Not You?", System.currentTimeMillis())
        compose.setContent { BudgetScreen() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Spent ₹378 of ₹5,000").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("₹4,622 left").assertExists()
    }
}
