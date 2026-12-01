package ai.prova.tryon.engine.di

import ai.prova.tryon.api.TryOnProvider
import ai.prova.tryon.engine.EngineConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds

/**
 * Engine bindings. Provider modules add themselves with `@Binds @IntoSet` /
 * `@Provides @IntoSet` into `Set<TryOnProvider>`; `:app` decides which provider modules
 * are in the build (design §4.2, §5.4).
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class EngineModule {

    /** Declares the set so the app builds even before any provider is added. */
    @Multibinds
    abstract fun tryOnProviders(): Set<TryOnProvider>

    companion object {
        @Provides
        fun engineConfig(): EngineConfig = EngineConfig()
    }
}
