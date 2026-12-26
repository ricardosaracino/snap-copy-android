package cc.snapcopy.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import cc.snapcopy.app.ui.clearGalleryOnOpen
import cc.snapcopy.app.ui.useSystemColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ThemeDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun openOption(label: String) {
        compose.onNodeWithContentDescription("Options").performClick()
        compose.onNodeWithText(label).assertIsDisplayed().performClick()
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun optionsShowThemeSaveLocationAndPrivacyInOrder() {
        compose.onNodeWithContentDescription("Options").performClick()
        val bounds = listOf("Theme", "Save location", "Privacy").map { label ->
            compose.onNodeWithText(label).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        for ((above, below) in bounds.zipWithNext()) {
            assertEquals(above.left, below.left, 1f)
            assertTrue(above.bottom <= below.top)
        }
        compose.onNodeWithText("Save location").performClick()
        compose.onNodeWithText("Browse folders").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
    }

    @Test
    fun privacyChangesOnlyAfterContinueAndSurvivesRecreation() {
        val context = compose.activity.applicationContext
        val original = context.clearGalleryOnOpen
        try {
            context.clearGalleryOnOpen = true
            openOption("Privacy")
            val clear = compose.onNodeWithText("Clear gallery on opening").assertIsSelected()
            val resume = compose.onNodeWithText("Resume last gallery")
            val proceed = compose.onNodeWithText("Continue").assertIsNotEnabled()
            resume.performClick().assertIsSelected()
            compose.onNodeWithText("Cancel").performClick()
            compose.runOnIdle { assertTrue(context.clearGalleryOnOpen) }

            openOption("Privacy")
            clear.assertIsSelected()
            resume.performClick()
            compose.activityRule.scenario.recreate()
            resume.assertIsSelected()
            compose.runOnIdle { assertTrue(context.clearGalleryOnOpen) }
            proceed.assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals(false, context.clearGalleryOnOpen) }

            compose.activityRule.scenario.recreate()
            openOption("Privacy")
            resume.assertIsSelected()
            clear.performClick()
            proceed.assertIsEnabled().performClick()
            compose.runOnIdle { assertTrue(context.clearGalleryOnOpen) }
        } finally {
            context.clearGalleryOnOpen = original
        }
    }

    @Test
    fun switchingColorsPersistsAcrossRecreationAndCanBeReversed() {
        val context = compose.activity.applicationContext
        val original = context.useSystemColors
        val current = if (original) "System" else "Snap Copy"
        val other = if (original) "Snap Copy" else "System"
        try {
            openOption("Theme")
            compose.onNodeWithText(current).assertIsSelected()
            val proceed = compose.onNodeWithText("Continue").assertIsNotEnabled()
            compose.onNodeWithText(other).performClick().assertIsSelected()
            compose.runOnIdle { assertEquals(original, context.useSystemColors) }
            compose.onNodeWithText("Cancel").performClick()

            openOption("Theme")
            compose.onNodeWithText(current).assertIsSelected()
            compose.onNodeWithText(other).performClick()
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText(other).assertIsSelected()
            compose.runOnIdle { assertEquals(original, context.useSystemColors) }
            proceed.assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals(!original, context.useSystemColors) }

            compose.activityRule.scenario.recreate()
            openOption("Theme")
            compose.onNodeWithText(other).assertIsSelected()
            compose.onNodeWithText(current).performClick()
            proceed.assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals(original, context.useSystemColors) }
        } finally {
            context.useSystemColors = original
        }
    }
}
