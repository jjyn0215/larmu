package app.larmu.core.data.di

import android.content.Context
import app.larmu.core.data.BuildConfig
import app.larmu.core.data.account.AccountRepository
import app.larmu.core.data.account.AndroidDeviceFacts
import app.larmu.core.data.account.GoogleConfig
import app.larmu.core.data.account.GoogleIdTokens
import app.larmu.core.data.account.IdTokenSource
import app.larmu.core.data.account.PolicyVersions
import app.larmu.core.data.account.PrefsSessionStore
import app.larmu.core.data.account.SessionStore
import app.larmu.core.data.net.ApiClient
import app.larmu.core.data.sync.AccountCore
import app.larmu.core.data.sync.AccountLedger
import app.larmu.core.data.sync.AccountSync
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import java.time.Clock
import javax.inject.Singleton
import okhttp3.OkHttpClient

/**
 * Where this build signs in (ADR 0043), provided by :app from its build type: [baseUrl] the server's `/api/v1` (empty: no
 * sign-in in this build), [devAuth] a debug build's `dev:` tokens for a dev-insecure server, [google] the Firebase project's
 * Google sign-in values (empty without -PlarmuFirebase).
 */
data class NetworkConfig(val baseUrl: String, val devAuth: Boolean, val google: GoogleConfig) {
    override fun toString() = "NetworkConfig(baseUrl=$baseUrl, devAuth=$devAuth, google=$google)"
}

/** Sign-in sources a build adds beside Google: a debug build's dev tokens (DevAuthModule in the debug source set), none in release. */
@Module
@InstallIn(SingletonComponent::class)
abstract class ExtraTokenSources {
    @Multibinds
    abstract fun extraTokenSources(): Set<IdTokenSource>
}

@Module
@InstallIn(SingletonComponent::class)
object AccountModule {
    @Provides
    @Singleton
    fun sessionStore(@ApplicationContext context: Context): SessionStore = PrefsSessionStore(context)

    @Provides
    @Singleton
    fun http(): OkHttpClient = ApiClient.http()

    @Provides
    @Singleton
    fun accounts(
        @ApplicationContext context: Context,
        config: NetworkConfig,
        store: SessionStore,
        http: OkHttpClient,
        extra: Set<@JvmSuppressWildcards IdTokenSource>,
    ): AccountRepository {
        val api = config.baseUrl.takeIf { it.isNotEmpty() }?.let { ApiClient.create(it, http) }
        val sources = listOf(GoogleIdTokens(context, config.google, http)) + extra
        return AccountRepository(api, store, sources, AndroidDeviceFacts(context), PolicyVersions(BuildConfig.TERMS_VERSION, BuildConfig.PRIVACY_VERSION))
    }

    /**
     * The account's state read into the account ledger (R3-2) and handed to the alarm core ([AccountCore], R3-2b): run when a
     * session starts and whenever the app comes to the front.
     */
    @Provides
    @Singleton
    fun accountSync(accounts: AccountRepository, ledger: AccountLedger, core: AccountCore, clock: Clock): AccountSync =
        AccountSync(accounts, ledger, core, clock)
}
