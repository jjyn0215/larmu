package app.larmu.engine

import android.app.Activity
import android.content.Intent
import kotlinx.datetime.Instant

/**
 * The way to a ring from inside the app (PRD 6.3.5 앱 활성 시 내부 전환): while something rings here, the app's main screen
 * always hands over to the ringing screen — whenever it comes to the front, and for a ring that starts while it is there.
 *
 * P0 2026-12-02 (S24+, fresh install, notifications not allowed yet): the system suppressed the ringing notification and its
 * full-screen intent, so the ring had sound and no screen; opening the app did not lead to one either, because the service
 * only switched to the ringing screen when an activity of the app was in front at the moment the ring began. Opening the
 * app is now always a way to stop a ring, whatever the notification settings are. An activity in front may start another
 * one; nothing here starts an activity from the background (PRD 6.3.5).
 */
object RingingEntry {
    /** The rings that still ring at [now]: a limited one past its deadline waits for the reconcile to close it, not for a screen. */
    fun ringing(rings: List<RingingRegistry.ActiveRing>, now: Instant): List<RingingRegistry.ActiveRing> =
        rings.filter { it.request.ringUntil > now }

    /** Opens the ringing screen over [activity] (its own task, PRD 6.3.5); [from] says which way in, for the field log. */
    fun open(activity: Activity, from: String, rings: Int) {
        AndroidEngineLog.event("ALARM_UI_ENTRY", mapOf("from" to from, "rings" to rings))
        RingScreenPresence.opening() // a ring starting now is posted quiet: its screen is on the way (DI-01)
        activity.startActivity(Intent(activity, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
