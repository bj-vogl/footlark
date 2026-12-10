package dev.placeholder.running

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith

/** With precise location granted, the map screen opens and always shows the OSM credit. */
@RunWith(AndroidJUnit4::class)
class MapScreenTest {
    private val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )
    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(permissions).around(composeRule)

    @Test
    fun mapShowsAttributionAndGpsStatus() {
        // A fresh install asks the first-start questions before the map.
        if (composeRule.onAllNodesWithTag("first_start_continue").fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithTag("first_start_continue").performClick()
        }
        composeRule.onNodeWithTag("map_attribution").assertIsDisplayed()
        composeRule.onNodeWithText("© OpenStreetMap contributors", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("gps_status").assertIsDisplayed()
    }
}
