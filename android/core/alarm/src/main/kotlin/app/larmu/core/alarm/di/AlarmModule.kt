package app.larmu.core.alarm.di

import app.larmu.core.alarm.AccountBook
import app.larmu.core.alarm.AlarmEngine
import app.larmu.core.alarm.AndroidOsAlarms
import app.larmu.core.alarm.AndroidUserUnlock
import app.larmu.core.alarm.AtomicFileDirectBootStore
import app.larmu.core.alarm.DirectBoot
import app.larmu.core.alarm.DirectBootLedger
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.OsAlarms
import app.larmu.core.alarm.PeriodicReconciles
import app.larmu.core.alarm.RecoveryReconciles
import app.larmu.core.alarm.Rechecks
import app.larmu.core.alarm.Reconciles
import app.larmu.core.alarm.ReservationBudget
import app.larmu.core.alarm.UserUnlock
import app.larmu.core.alarm.LedgerAccountBook
import app.larmu.core.alarm.WorkManagerReconciles
import app.larmu.core.alarm.ring.AndroidRinger
import app.larmu.core.alarm.ring.Ringer
import app.larmu.core.data.sync.AccountCore
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Qualifier
import javax.inject.Singleton

/** The process-wide scope of work that outlives a screen (a receiver's `goAsync`, a save the user left the screen during). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AlarmScope

@Module
@InstallIn(SingletonComponent::class)
abstract class AlarmModule {
    @Binds
    abstract fun osAlarms(impl: AndroidOsAlarms): OsAlarms

    @Binds
    abstract fun ringer(impl: AndroidRinger): Ringer

    @Binds
    abstract fun unlock(impl: AndroidUserUnlock): UserUnlock

    /** The reconciles a reconcile asks for once a doubt it left ends (ADR 0038 decision 10). */
    @Binds
    abstract fun rechecks(impl: Reconciles): Rechecks

    /** The periodic reconcile (PRD 6.3.6): WorkManager. */
    @Binds
    abstract fun periodic(impl: WorkManagerReconciles): PeriodicReconciles

    /** The recovery broadcasts' reconciles, run without holding the broadcast: WorkManager. */
    @Binds
    abstract fun recovery(impl: WorkManagerReconciles): RecoveryReconciles

    /** The account alarms the alarm core rings and the deliveries it takes (R3-2b, ADR 0045). */
    @Binds
    abstract fun accounts(impl: LedgerAccountBook): AccountBook

    companion object {
        @Provides
        @Singleton
        @AlarmScope
        fun scope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** The Direct Boot copy in device-protected storage, read by the alarm core before the first unlock (ADR 0041). */
        @Provides
        @Singleton
        fun directBoot(unlock: UserUnlock, store: AtomicFileDirectBootStore, log: EngineLog): DirectBoot =
            DirectBoot(unlock, DirectBootLedger(store, log))

        /** Account sync hands what it took to the alarm core (R3-2b, ADR 0045). */
        @Provides
        fun accountCore(engine: AlarmEngine): AccountCore = AccountCore { engine.takeAccount(it) }

        /** ADR 0037: 480 alarms in AlarmManager, 400 of them for planned occurrences. */
        @Provides
        fun budget(): ReservationBudget = ReservationBudget.DEFAULT
    }
}
