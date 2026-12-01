package app.larmu.engine

/**
 * How this device rings (PRD 3.1 기기별 소리/진동). The names are stored in the ledger, the Direct Boot copy and ring intents, so they
 * do not change: [SOUND] is sound with vibration, [SOUND_ONLY] sound without vibration (2026-10-24 사용자 결정 소리만).
 */
enum class RingingMode(val sound: Boolean, val vibration: Boolean) {
    VIBRATE_ONLY(sound = false, vibration = true),
    SOUND(sound = true, vibration = true),
    SOUND_ONLY(sound = true, vibration = false),
}
