package app.larmu.core.alarm.ring

import android.content.Context
import android.net.Uri
import app.larmu.core.alarm.R
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The bundled alarm sounds as resources (`res/raw/<id>`, copied from ui-contract/sound by the `bundledSounds` task) and their
 * ramps (the manifest, `res/raw/larmu_sounds`). App resources are readable before the first unlock too.
 */
@Singleton
class BundledSounds @Inject constructor(@ApplicationContext private val context: Context) {
    /** The raw resource of each bundled id (the same list as `AlarmSounds.BUNDLED`, checked by a test). */
    val resources: Map<String, Int> = mapOf(
        "larmu_wind_chimes" to R.raw.larmu_wind_chimes,
        "larmu_pendulum_clock" to R.raw.larmu_pendulum_clock,
        "larmu_wind_up_clock" to R.raw.larmu_wind_up_clock,
        "larmu_electronic_alarm" to R.raw.larmu_electronic_alarm,
        "larmu_dawn_birds" to R.raw.larmu_dawn_birds,
        "larmu_blackbird" to R.raw.larmu_blackbird,
        "larmu_steel_drum" to R.raw.larmu_steel_drum,
    )

    private val ramps: Map<String, VolumeRamp> by lazy {
        val text = context.resources.openRawResource(R.raw.larmu_sounds).use { it.readBytes().decodeToString() }
        Json.parseToJsonElement(text).jsonObject.getValue("sounds").jsonArray.associate { element ->
            val sound = element.jsonObject
            val ramp = sound["ramp"]?.jsonObject
            sound.getValue("id").jsonPrimitive.content to
                VolumeRamp(ramp?.get("seconds")?.jsonPrimitive?.double ?: 0.0, ramp?.get("fromDb")?.jsonPrimitive?.double ?: 0.0)
        }
    }

    fun uri(id: String): Uri? = resources[id]?.let { Uri.parse("android.resource://${context.packageName}/$it") }

    fun ramp(id: String): VolumeRamp = ramps[id] ?: VolumeRamp.NONE
}
