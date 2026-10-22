package app.larmu

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import app.larmu.engine.RingingMode
import app.larmu.spike.Spike
import java.lang.ref.WeakReference

/** Debug-only launcher. redroid_probe.py drives it with `am start --es op ...`. */
class AlarmSpikeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
        setContent { MaterialTheme { Column {
            Text("Larmu Spike — debug only")
            Button(onClick = { Spike.schedule(this@AlarmSpikeActivity, 10_000, 10_000, RingingMode.VIBRATE_ONLY, "button-vibrate", "Asia/Seoul") }) { Text("10 seconds: vibration") }
            Button(onClick = { Spike.schedule(this@AlarmSpikeActivity, 10_000, 10_000, RingingMode.SOUND, "button-sound", "Asia/Seoul") }) { Text("10 seconds: sound + vibration") }
            Button(onClick = { Spike.status(this@AlarmSpikeActivity, "BUTTON") }) { Text("Log readiness") }
            Button(onClick = { Spike.cancel(this@AlarmSpikeActivity, "BUTTON") }) { Text("Cancel / stop") }
        } } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handle(intent) }

    private fun handle(intent: Intent) {
        val case = intent.getStringExtra("case") ?: "probe"
        val mode = RingingMode.valueOf(intent.getStringExtra("mode") ?: RingingMode.VIBRATE_ONLY.name)
        val duration = intent.getLongExtra("durationMs", 10_000)
        when (val op = intent.getStringExtra("op")) {
            null, "status" -> Unit
            "schedule" -> Spike.schedule(this, intent.getLongExtra("delayMs", 5_000), duration, mode, case, intent.getStringExtra("zone") ?: "Asia/Seoul")
            // Foreground-started FGS experiment; "type" forces a foreground service type.
            "start" -> Spike.start(this, case, mode, duration, "foreground-op", intent.getLongExtra("type", -1).toInt().takeIf { it >= 0 }, background = false)
            "stop" -> Spike.cancel(this, "OP_STOP")
            "dismiss" -> Spike.stopRinging(this, "DISMISS")
            // TIME_SET cannot be sent from the redroid shell; this only exercises the same reconcile path.
            "reconcile" -> Spike.reconcile(this, intent.getStringExtra("reason") ?: "DEBUG_RECONCILE")
            else -> Spike.event("UNKNOWN_OP", "op" to op)
        }
        Spike.status(this, intent.getStringExtra("op") ?: "launch")
        if (intent.getStringExtra("op") == null) Spike.reconcile(this, "APP_START")
    }

    override fun onResume() { super.onResume(); Spike.foreground = WeakReference(this) }
    override fun onPause() { Spike.foreground = null; super.onPause() }
}
