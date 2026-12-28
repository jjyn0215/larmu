package app.larmu.core.alarm.ring

import android.content.Context
import android.content.Intent

/**
 * The words of the ringing notifications, from the module that has the contract strings (`:feature:ringing`, ADR 0038): the
 * alarm core depends on no strings itself (ADR 0034).
 */
interface RingingTexts {
    /** The ring's name: its alarm's title, or the generic one when it is not known. */
    fun title(ring: Ring): String

    /** The name shown on the lock screen instead of the title (`ring.generic`). */
    fun generic(): String

    /** `ring.ringing`. */
    fun ringing(): String

    /** `ring.alsoRinging`: [others] more rings under way. */
    fun alsoRinging(others: Int): String

    /** The snooze button (`app.ring.again`, PRD 4 울림 화면 원칙). */
    fun snooze(minutes: Int): String

    /** The dismiss button (`app.ring.stop`). */
    fun dismiss(): String

    /** The user-visible name of a notification channel ([RingingNotifications] channel IDs). */
    fun channelName(channelId: String): String
}

/** The ringing screen (`app.larmu.engine.AlarmActivity`, the old app's name, in `:feature:ringing`): opened by its name from here. */
object RingScreen {
    const val ACTIVITY = "app.larmu.engine.AlarmActivity"

    fun intent(context: Context): Intent = Intent().setClassName(context, ACTIVITY)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
}
