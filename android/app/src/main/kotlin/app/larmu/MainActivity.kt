package app.larmu

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.larmu.core.alarm.AlarmEngine
import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.designsystem.theme.LarmuTheme
import app.larmu.navigation.LarmuNavHost
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The launcher Activity; its name is the old app's (`app.larmu.MainActivity`), which home screen shortcuts point to. */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var engine: Lazy<AlarmEngine>
    @Inject @AlarmScope lateinit var scope: CoroutineScope

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            LarmuTheme {
                LarmuNavHost()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // PRD 6.3.9 self-heal: every time the app comes to the front (the Activity runs only after the first unlock).
        scope.launch { engine.get().reconcileAll("APP_START") }
    }
}
