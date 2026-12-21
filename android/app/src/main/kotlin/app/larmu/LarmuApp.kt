package app.larmu

import android.app.Application
import dagger.hilt.android.HiltAndroidApp

/**
 * The Hilt root. The application and its graph are also created before the first unlock (Direct Boot, from R2): no singleton
 * may open credential-encrypted storage (Room, the regular DataStore) in its constructor (native-migration-plan 2.3).
 */
@HiltAndroidApp
class LarmuApp : Application()
