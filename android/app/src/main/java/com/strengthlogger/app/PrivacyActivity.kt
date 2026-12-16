package com.strengthlogger.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import com.strengthlogger.app.ui.MARGIN
import com.strengthlogger.app.ui.Page
import com.strengthlogger.app.ui.StrengthTheme
import com.strengthlogger.app.ui.type

/** What Health Connect opens when you ask it why this app wants to know. */
class PrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            StrengthTheme {
                Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
                    Page("Your sleep", ::finish) {
                        item {
                            Text(
                                "Caliber reads when and how long you slept, to show it next to your workouts and to suggest easier ones after a bad night. " +
                                    "It stays on this phone, and in your own Google Drive backup if you use that. Nobody else gets to see it.",
                                Modifier.padding(horizontal = MARGIN), style = type.bodyLarge,
                            )
                        }
                    }
                }
            }
        }
    }
}
