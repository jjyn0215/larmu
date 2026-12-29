package app.larmu.core.alarm.di

import app.larmu.core.alarm.ready.AndroidReadinessReader
import app.larmu.core.alarm.ready.ReadinessReader
import app.larmu.core.alarm.ready.ReadinessStore
import app.larmu.core.alarm.ready.SharedPreferencesReadinessStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** 울림 준비's system reads and what it remembers (apart from the alarm core's module). */
@Module
@InstallIn(SingletonComponent::class)
abstract class ReadinessModule {
    @Binds
    abstract fun reader(reader: AndroidReadinessReader): ReadinessReader

    @Binds
    abstract fun store(store: SharedPreferencesReadinessStore): ReadinessStore
}
