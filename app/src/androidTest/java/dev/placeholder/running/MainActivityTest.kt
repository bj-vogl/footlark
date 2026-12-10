package dev.placeholder.running

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Fresh install, no permission granted: the app must open on the explanation screen,
 * never crash. (connectedAndroidTest installs the app fresh before each run.)
 */
@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun withoutPermissionShowsExplanation() {
        composeRule.onNodeWithText("Show where you run").assertIsDisplayed()
        composeRule.onNodeWithText("Allow location").assertIsDisplayed()
    }
}
