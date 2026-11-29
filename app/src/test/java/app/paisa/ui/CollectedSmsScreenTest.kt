package app.paisa.ui

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class CollectedSmsScreenTest {

    @get:Rule val compose = createComposeRule()

    @Test fun allowButtonDoesNotCrash() {
        compose.setContent { CollectedSmsScreen() }
        compose.onNodeWithText("Allow SMS access").performClick()
        compose.waitForIdle()
    }

    @Test fun grantedScreenShowsCollector() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
        compose.setContent { CollectedSmsScreen() }
        compose.onNodeWithText("Collected bank SMS").assertExists()
        compose.onNodeWithText("Scan inbox").performClick()
        compose.waitForIdle()
    }
}
