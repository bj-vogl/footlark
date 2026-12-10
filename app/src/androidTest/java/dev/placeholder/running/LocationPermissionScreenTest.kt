package dev.placeholder.running

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.permissions.LocationPermissionScreen
import dev.placeholder.running.permissions.LocationPermissionStep
import dev.placeholder.running.ui.theme.RunningTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocationPermissionScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var requests = 0
    private var settingsOpened = 0

    private fun show(step: LocationPermissionStep) = composeRule.setContent {
        RunningTheme {
            LocationPermissionScreen(step, onRequestPermission = { requests++ }, onOpenAppSettings = { settingsOpened++ })
        }
    }

    @Test
    fun explainAsksForPermission() {
        show(LocationPermissionStep.Explain)
        composeRule.onNodeWithText("Allow location").performClick()
        assertEquals(1, requests)
    }

    @Test
    fun approximateOnlyExplainsPreciseAndOffersBothWays() {
        show(LocationPermissionStep.ApproximateOnly)
        composeRule.onNodeWithText("Precise location needed").assertIsDisplayed()
        composeRule.onNodeWithText("Allow precise location").performClick()
        composeRule.onNodeWithText("Open app settings").performClick()
        assertEquals(1, requests)
        assertEquals(1, settingsOpened)
    }

    @Test
    fun deniedOnceCanAskAgain() {
        show(LocationPermissionStep.DeniedCanAskAgain)
        composeRule.onNodeWithText("Location is turned off for Footlark").assertIsDisplayed()
        composeRule.onNodeWithText("Allow location").performClick()
        assertEquals(1, requests)
    }

    @Test
    fun deniedPermanentlyPointsToSettings() {
        show(LocationPermissionStep.DeniedPermanently)
        composeRule.onNodeWithText("Open app settings").performClick()
        assertEquals(1, settingsOpened)
        assertEquals(0, requests)
    }
}
