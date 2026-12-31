package app.larmu.di

import app.larmu.BuildConfig
import app.larmu.core.data.account.GoogleConfig
import app.larmu.core.data.di.NetworkConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** This build's sign-in configuration (app/build.gradle.kts, ADR 0043). */
@Module
@InstallIn(SingletonComponent::class)
object ConfigModule {
    @Provides
    fun network(): NetworkConfig = NetworkConfig(
        baseUrl = BuildConfig.API_BASE_URL,
        devAuth = BuildConfig.DEV_AUTH,
        google = GoogleConfig(BuildConfig.GOOGLE_WEB_CLIENT_ID, BuildConfig.GOOGLE_API_KEY),
    )
}
