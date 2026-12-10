package dev.placeholder.running

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.summary.detectTwoFingerTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The small summary map inside the scrolling page: two fingers zoom the map,
 * one finger still scrolls the page and never reaches the map.
 */
@RunWith(AndroidJUnit4::class)
class TwoFingerMapGestureTest {
    @get:Rule
    val rule = createComposeRule()

    private var zoom = 1f
    private var gestures = 0
    private lateinit var scroll: ScrollState

    private fun page() = rule.setContent {
        scroll = rememberScrollState()
        Column(Modifier.verticalScroll(scroll)) {
            Box(
                Modifier.fillMaxWidth().height(320.dp).testTag("map").pointerInput(Unit) {
                    detectTwoFingerTransform { _, _, z ->
                        zoom *= z
                        gestures++
                    }
                },
            )
            Spacer(Modifier.height(3000.dp))
        }
    }

    @Test
    fun pinchingWithTwoFingersZoomsTheMap() {
        page()
        rule.onNodeWithTag("map").performTouchInput {
            pinch(
                start0 = center - Offset(40f, 0f), end0 = center - Offset(160f, 0f),
                start1 = center + Offset(40f, 0f), end1 = center + Offset(160f, 0f),
            )
        }
        rule.waitForIdle()
        assertTrue("zoom factor $zoom", zoom > 2f)
        assertEquals("the page did not scroll", 0, scroll.value)
    }

    @Test
    fun oneFingerScrollsThePageNotTheMap() {
        page()
        rule.onNodeWithTag("map").performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertEquals("map gestures", 0, gestures)
        assertTrue("page scrolled by ${scroll.value}", scroll.value > 0)
    }
}
