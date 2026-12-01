package ai.prova.core.security.testing

import ai.prova.core.security.CryptoKeys
import ai.prova.core.security.TinkConfig
import com.google.crypto.tink.Aead
import com.google.crypto.tink.Configuration
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.StreamingAead
import com.google.crypto.tink.aead.PredefinedAeadParameters
import com.google.crypto.tink.streamingaead.PredefinedStreamingAeadParameters

/**
 * Real Tink encryption with keys held only in memory, for JVM tests (the Android
 * Keystore isn't available under Robolectric). [destroy] replaces the keys, so data
 * encrypted before can no longer be read, as on a device.
 */
class InMemoryCryptoKeys : CryptoKeys {
    private var aead: Aead
    private var streamingAead: StreamingAead

    var destroyCount: Int = 0
        private set

    init {
        TinkConfig.register()
        aead = newAead()
        streamingAead = newStreamingAead()
    }

    override fun aead(): Aead = aead

    override fun streamingAead(): StreamingAead = streamingAead

    override fun destroy() {
        destroyCount++
        aead = newAead()
        streamingAead = newStreamingAead()
    }

    private fun newAead(): Aead =
        KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM, CONFIG)
            .getPrimitive(CONFIG, Aead::class.java)

    private fun newStreamingAead(): StreamingAead =
        KeysetHandle.generateNew(PredefinedStreamingAeadParameters.AES256_GCM_HKDF_4KB, CONFIG)
            .getPrimitive(CONFIG, StreamingAead::class.java)

    private companion object {
        val CONFIG: Configuration get() = RegistryConfiguration.get()
    }
}
