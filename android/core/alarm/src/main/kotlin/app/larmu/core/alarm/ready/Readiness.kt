package app.larmu.core.alarm.ready

import android.app.NotificationManager

/**
 * 울림 준비 (PRD 4 기기 / 준비 상태, design `ready`): what this device lets a ring do, in the design's order. Read-only: the app
 * never changes a permission, the volume or a battery setting itself; it says what is off and opens the system screen for it.
 */
enum class ReadyItem { EXACT, NOTIFICATIONS, FULL_SCREEN, VOLUME, BATTERY }

/**
 * design `rstate`: [OK] 정상; [ASK] 허용 필요 (Android's own prompt can still be shown); [OFF] 꺼짐 (denied or switched off);
 * [CHECK] 확인 필요 (a recommendation: battery optimization); [LIMITED] 제한됨 (battery use restricted).
 */
enum class ReadyState { OK, ASK, OFF, CHECK, LIMITED }

/** What the device says, read at once ([ReadinessReader]). */
data class ReadyFacts(
    /** Exact alarms may be set (only API 31 and 32 can take it away: 33+ holds `USE_EXACT_ALARM`). */
    val exactAllowed: Boolean,
    /** The app's notifications are on (API 33+: the permission granted, and not switched off since). */
    val notificationsEnabled: Boolean,
    /**
     * The ringing notification's channel importance (`NotificationManager.IMPORTANCE_*`, the person can change it; a channel not
     * made yet reads as [NotificationManager.IMPORTANCE_HIGH], what it is made with). [NotificationManager.IMPORTANCE_NONE]:
     * blocked, the ring shows no notification and no full-screen intent. Below high: the notification shows, but Android opens no
     * full-screen intent for it (on every version: not important enough) and it does not pop on screen.
     */
    val ringingChannelImportance: Int,
    /** API 33+, the permission not granted and never asked: Android's prompt can still show. */
    val notificationsAskable: Boolean,
    /** The ringing notification may open the ringing screen over the lock screen (API 34+ `canUseFullScreenIntent`). */
    val fullScreenAllowed: Boolean,
    val alarmVolume: Int,
    val ignoringBatteryOptimizations: Boolean,
    /** The person restricted the app's battery use (`ActivityManager.isBackgroundRestricted`). */
    val backgroundRestricted: Boolean,
)

/**
 * Each check's state ([of]); [issues] are the checks not [ReadyState.OK], in order: what 오늘 counts and the screen lists first.
 * [byChannel]: the checks off only because of the ringing channel, whose fix is that channel's settings screen.
 * [byNotifications]: the checks off only because the app's notifications are off, whose fix is the notifications' own.
 */
data class Readiness(
    val states: Map<ReadyItem, ReadyState>,
    val byChannel: Set<ReadyItem> = emptySet(),
    val byNotifications: Set<ReadyItem> = emptySet(),
) {
    val issues: List<ReadyItem> get() = ReadyItem.entries.filter { state(it) != ReadyState.OK }

    fun state(item: ReadyItem): ReadyState = states.getValue(item)

    companion object {
        /**
         * A full-screen intent needs its notification shown, at high importance. So the app's notifications off are 알림 and 전체
         * 화면 꺼짐 both, the fix of each the notifications' (Android's prompt, the app's notification settings). The ringing channel
         * blocked is 알림 꺼짐 (notifications on, the channel off) and 전체 화면 꺼짐; below high it is 전체 화면 꺼짐 only (the
         * notification still shows, the ringing screen does not open over the lock screen); either way the fix is the channel's
         * settings. When the full-screen permission is off too, its page comes first (the other cause's next, once it is back).
         */
        fun of(facts: ReadyFacts): Readiness {
            val blocked = facts.ringingChannelImportance == NotificationManager.IMPORTANCE_NONE
            val low = facts.ringingChannelImportance > NotificationManager.IMPORTANCE_NONE &&
                facts.ringingChannelImportance < NotificationManager.IMPORTANCE_HIGH
            return Readiness(
                mapOf(
                    ReadyItem.EXACT to if (facts.exactAllowed) ReadyState.OK else ReadyState.OFF,
                    ReadyItem.NOTIFICATIONS to when {
                        facts.notificationsEnabled && !blocked -> ReadyState.OK
                        !facts.notificationsEnabled && facts.notificationsAskable -> ReadyState.ASK
                        else -> ReadyState.OFF
                    },
                    ReadyItem.FULL_SCREEN to
                        if (facts.fullScreenAllowed && facts.notificationsEnabled && !blocked && !low) ReadyState.OK else ReadyState.OFF,
                    ReadyItem.VOLUME to if (facts.alarmVolume > 0) ReadyState.OK else ReadyState.OFF,
                    ReadyItem.BATTERY to when {
                        facts.backgroundRestricted -> ReadyState.LIMITED
                        !facts.ignoringBatteryOptimizations -> ReadyState.CHECK
                        else -> ReadyState.OK
                    },
                ),
                byChannel = buildSet {
                    if (facts.notificationsEnabled && blocked) add(ReadyItem.NOTIFICATIONS)
                    if (facts.fullScreenAllowed && facts.notificationsEnabled && (blocked || low)) add(ReadyItem.FULL_SCREEN)
                },
                byNotifications = if (facts.fullScreenAllowed && !facts.notificationsEnabled) setOf(ReadyItem.FULL_SCREEN) else emptySet(),
            )
        }
    }
}
