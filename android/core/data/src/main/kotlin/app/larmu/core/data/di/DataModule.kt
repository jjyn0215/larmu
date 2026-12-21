package app.larmu.core.data.di

import android.content.Context
import androidx.room.Room
import app.larmu.core.data.AlarmRepository
import app.larmu.core.data.LedgerStore
import app.larmu.core.data.RoomAlarmRepository
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.db.LarmuDatabase
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {
    @Binds
    abstract fun alarms(impl: RoomAlarmRepository): AlarmRepository

    @Binds
    abstract fun ledger(impl: RoomLedgerStore): LedgerStore

    companion object {
        /**
         * Built on first use, opened on the first query. Users get it through `dagger.Lazy` (ADR 0034: nothing made at
         * startup, which also runs before the first unlock, may open credential-encrypted storage).
         */
        @Provides
        @Singleton
        fun database(@ApplicationContext context: Context): LarmuDatabase =
            Room.databaseBuilder(context, LarmuDatabase::class.java, LarmuDatabase.NAME).build()

        /** Wall time (UTC instants); tests replace it. */
        @Provides
        @Singleton
        fun clock(): Clock = Clock.systemUTC()
    }
}
