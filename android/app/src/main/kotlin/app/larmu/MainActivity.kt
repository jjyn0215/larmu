package app.larmu

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.larmu.core.designsystem.theme.LarmuTheme
import app.larmu.navigation.LarmuNavHost
import dagger.hilt.android.AndroidEntryPoint

/** The launcher Activity; its name is the old app's (`app.larmu.MainActivity`), which home screen shortcuts point to. */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            LarmuTheme {
                LarmuNavHost()
            }
        }
    }
}
