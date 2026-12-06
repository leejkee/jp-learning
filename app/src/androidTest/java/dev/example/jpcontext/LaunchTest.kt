package dev.example.jpcontext

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

class LaunchTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()

    @Test fun homeIsVisibleAfterLaunch() {
        screen.onNodeWithText(screen.activity.getString(R.string.ready)).assertIsDisplayed()
    }
}
