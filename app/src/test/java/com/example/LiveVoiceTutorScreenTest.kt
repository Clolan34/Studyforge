package com.example

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.ui.screens.LiveVoiceTutorScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class LiveVoiceTutorScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun unconfiguredBuildDisablesMicrophoneAndOffersTextTutor() {
        var openedTextTutor = false
        compose.setContent {
            MaterialTheme {
                LiveVoiceTutorScreen(onOpenTextTutor = { openedTextTutor = true }, hasFirebaseConfig = false)
            }
        }
        compose.onNodeWithText("Live voice isn’t set up in this build. Connect StudyForge to Firebase AI Logic first.")
            .assertExists()
        compose.onNodeWithTag("live_voice_start").assertIsNotEnabled()
        compose.onNodeWithTag("live_voice_stop").assertDoesNotExist()
        compose.onNodeWithTag("live_voice_open_text").performClick()
        compose.runOnIdle { assertTrue(openedTextTutor) }
    }
}
