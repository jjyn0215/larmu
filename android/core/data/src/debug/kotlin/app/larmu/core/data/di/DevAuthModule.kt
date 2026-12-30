package app.larmu.core.data.di

import app.larmu.core.data.account.DevIdTokens
import app.larmu.core.data.account.IdTokenSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.ElementsIntoSet

/**
 * A debug build's dev tokens (ADR 0043 decision 3): in this source set only, so a release build has no dev sign-in code at all,
 * and bound only when the build asks for it ([NetworkConfig.devAuth], `-PlarmuDevAuth=true`).
 */
@Module
@InstallIn(SingletonComponent::class)
object DevAuthModule {
    @Provides
    @ElementsIntoSet
    fun devTokens(config: NetworkConfig): Set<IdTokenSource> = if (config.devAuth) setOf(DevIdTokens()) else emptySet()
}
