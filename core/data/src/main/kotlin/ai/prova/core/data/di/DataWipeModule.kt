package ai.prova.core.data.di

import ai.prova.core.data.DataWipeHook
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds

@Module
@InstallIn(SingletonComponent::class)
abstract class DataWipeModule {
    /** Declares the set so "Delete all my data" works with no hooks contributed. */
    @Multibinds
    abstract fun wipeHooks(): Set<DataWipeHook>
}
