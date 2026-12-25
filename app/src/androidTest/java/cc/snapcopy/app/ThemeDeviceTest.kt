package cc.snapcopy.app

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import cc.snapcopy.app.ui.useSystemColors
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ThemeDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun switchingColorsPersistsAcrossRecreationAndCanBeReversed() {
        val context = compose.activity.applicationContext
        val original = context.useSystemColors
        val current = if (original) "System" else "Snap Copy"
        val other = if (original) "Snap Copy" else "System"
        try {
            val colors = compose.onNodeWithContentDescription("App colors")
            colors.performClick()
            compose.onNodeWithText(current).assertIsSelected()
            val proceed = compose.onNodeWithText("Continue").assertIsNotEnabled()
            compose.onNodeWithText(other).performClick().assertIsSelected()
            compose.runOnIdle { assertEquals(original, context.useSystemColors) }
            compose.onNodeWithText("Cancel").performClick()

            colors.performClick()
            compose.onNodeWithText(current).assertIsSelected()
            compose.onNodeWithText(other).performClick()
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText(other).assertIsSelected()
            compose.runOnIdle { assertEquals(original, context.useSystemColors) }
            proceed.assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals(!original, context.useSystemColors) }

            compose.activityRule.scenario.recreate()
            colors.performClick()
            compose.onNodeWithText(other).assertIsSelected()
            compose.onNodeWithText(current).performClick()
            proceed.assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals(original, context.useSystemColors) }
        } finally {
            context.useSystemColors = original
        }
    }
}
