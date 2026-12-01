package ai.prova.tryon.provider.fake.di

import ai.prova.tryon.api.TryOnProvider
import ai.prova.tryon.provider.fake.FakeTryOnProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Singleton

/** Adds the fake to the provider registry in builds that include this module (debug only). */
@Module
@InstallIn(SingletonComponent::class)
object FakeProviderModule {
    @Provides
    @IntoSet
    @Singleton
    fun fakeProvider(): TryOnProvider = FakeTryOnProvider()
}
