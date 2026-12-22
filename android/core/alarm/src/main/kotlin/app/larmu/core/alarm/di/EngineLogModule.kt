package app.larmu.core.alarm.di

import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.LogcatEngineLog
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** The engine's log, apart from [AlarmModule] so a test can replace it alone (`@UninstallModules`). */
@Module
@InstallIn(SingletonComponent::class)
abstract class EngineLogModule {
    @Binds
    abstract fun engineLog(impl: LogcatEngineLog): EngineLog
}
