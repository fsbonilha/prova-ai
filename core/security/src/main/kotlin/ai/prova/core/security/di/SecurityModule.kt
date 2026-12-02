package ai.prova.core.security.di

import ai.prova.core.security.AndroidKeystoreMasterKey
import ai.prova.core.security.CryptoKeys
import ai.prova.core.security.EncryptedImageStore
import ai.prova.core.security.EncryptedSecretStore
import ai.prova.core.security.ImageStore
import ai.prova.core.security.IoDispatcher
import ai.prova.core.security.KeystoreCryptoKeys
import ai.prova.core.security.MasterKey
import ai.prova.core.security.SecretStore
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

@Module
@InstallIn(SingletonComponent::class)
abstract class SecurityModule {
    @Binds
    abstract fun cryptoKeys(impl: KeystoreCryptoKeys): CryptoKeys

    @Binds
    abstract fun masterKey(impl: AndroidKeystoreMasterKey): MasterKey

    @Binds
    abstract fun secretStore(impl: EncryptedSecretStore): SecretStore

    @Binds
    abstract fun imageStore(impl: EncryptedImageStore): ImageStore

    companion object {
        @Provides
        @IoDispatcher
        fun ioDispatcher(): CoroutineDispatcher = Dispatchers.IO
    }
}
