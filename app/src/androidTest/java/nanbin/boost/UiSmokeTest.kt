package nanbin.boost

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * UI smoke test for the MD3 shell. The clock is frozen because the home
 * screen keeps an endless refresh animation while the LAN scan runs.
 */
class UiSmokeTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Before
    fun freezeClock() {
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(500)
    }

    @Test
    fun homeShowsBrandAndActions() {
        compose.onNodeWithText("扫码直接连接").assertIsDisplayed()
        compose.onNodeWithText("已配对的电脑").assertIsDisplayed()
    }

    @Test
    fun pairingMethodsAreSelectable() {
        compose.onNodeWithText("局域网验证码").performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("扫码").assertIsDisplayed()
        compose.onNodeWithText("验证码").assertIsDisplayed()
        compose.onNodeWithText("手动").assertIsDisplayed()
    }
}
