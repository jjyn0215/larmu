package app.larmu.feature.ringing

import android.content.Context
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.alarm.ring.RingingNotifications
import app.larmu.core.alarm.ring.RingingTexts
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.text.NumberFormat
import javax.inject.Inject
import app.larmu.core.designsystem.R as Contract

/**
 * The ringing notifications' words from the contract strings (`:core:designsystem`, the language the app shows) and this
 * module's channel names. Read when a notification is made, so a language change applies to the next one.
 */
class ContractRingingTexts @Inject constructor(@ApplicationContext private val context: Context) : RingingTexts {
    override fun title(ring: Ring): String = ring.title ?: generic()

    override fun generic(): String = context.getString(Contract.string.ring_generic)

    override fun ringing(): String = context.getString(Contract.string.ring_ringing)

    override fun alsoRinging(others: Int): String = context.getString(Contract.string.ring_alsoRinging, number(others))

    override fun snooze(minutes: Int): String = context.getString(Contract.string.app_ring_again, number(minutes))

    override fun dismiss(): String = context.getString(Contract.string.app_ring_stop)

    override fun channelName(channelId: String): String = context.getString(
        when (channelId) {
            RingingNotifications.CHANNEL_RINGING -> R.string.engine_channel_ringing
            RingingNotifications.CHANNEL_RINGING_SHOWN -> R.string.engine_channel_ringing_shown
            RingingNotifications.CHANNEL_LIMITED -> R.string.engine_channel_limited
            RingingNotifications.CHANNEL_LIMITED_SOUND -> R.string.engine_channel_limited_sound
            RingingNotifications.CHANNEL_LIMITED_VIBRATE -> R.string.engine_channel_limited_vibrate
            else -> error("unknown channel $channelId")
        },
    )

    private fun number(n: Int): String = NumberFormat.getIntegerInstance(context.resources.configuration.locales[0]).format(n)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RingingTextsModule {
    @Binds
    abstract fun texts(impl: ContractRingingTexts): RingingTexts
}
