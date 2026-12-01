package edu.sswu.harudam

import android.os.Bundle
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import edu.sswu.harudam.util.SharedLinkIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import edu.sswu.harudam.navigation.AppNavGraph
import edu.sswu.harudam.ui.theme.HarudamTheme
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    private var pendingSharedLink by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        SharedLinkIntent.extract(intent)?.let { pendingSharedLink = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pending_shared_link", pendingSharedLink)
        super.onSaveInstanceState(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingSharedLink = if (savedInstanceState != null) {
            savedInstanceState.getString("pending_shared_link")
        } else SharedLinkIntent.extract(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )

        setContent {
            HarudamTheme {
                Surface(
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeDrawingPadding()
                    ) {
                        AppNavGraph(
                            sharedLink = pendingSharedLink,
                            onSharedLinkConsumed = { pendingSharedLink = null }
                        )
                    }
                }
            }
        }
    }
}