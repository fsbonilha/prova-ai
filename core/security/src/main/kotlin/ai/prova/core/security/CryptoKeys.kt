package ai.prova.core.security

import android.content.Context
import android.util.Base64
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.Parameters
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.StreamingAead
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.PredefinedAeadParameters
import com.google.crypto.tink.integration.android.AndroidKeystore
import com.google.crypto.tink.streamingaead.PredefinedStreamingAeadParameters
import com.google.crypto.tink.streamingaead.StreamingAeadConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The app's encryption keys (design §4.5, §7.1). */
interface CryptoKeys {
    /** For small values such as API keys. */
    fun aead(): Aead

    /** For files such as photos and results. */
    fun streamingAead(): StreamingAead

    /** Permanently deletes the keys. Anything encrypted with them can't be read again. */
    fun destroy()
}

/**
 * Tink keysets stored in private SharedPreferences, **always** encrypted with an AES-GCM
 * master key held in the Android Keystore (never exported).
 *
 * Keysets are managed here rather than with Tink's AndroidKeysetManager, which falls back
 * to writing and reading keysets in the clear when the Keystore misbehaves. Here any
 * Keystore error fails the operation, and a stored keyset that isn't encrypted with the
 * master key is rejected.
 */
@Singleton
class KeystoreCryptoKeys @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : CryptoKeys {

    private val lock = Any()
    private var aead: Aead? = null
    private var streamingAead: StreamingAead? = null

    override fun aead(): Aead = synchronized(lock) {
        aead ?: keyset(AEAD_KEYSET, PredefinedAeadParameters.AES256_GCM)
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
            .also { aead = it }
    }

    override fun streamingAead(): StreamingAead = synchronized(lock) {
        streamingAead ?: keyset(STREAMING_KEYSET, PredefinedStreamingAeadParameters.AES256_GCM_HKDF_4KB)
            .getPrimitive(RegistryConfiguration.get(), StreamingAead::class.java)
            .also { streamingAead = it }
    }

    override fun destroy() = synchronized(lock) {
        aead = null
        streamingAead = null
        context.deleteSharedPreferences(KEYSET_PREFS)
        if (AndroidKeystore.hasKey(MASTER_KEY_ALIAS)) AndroidKeystore.deleteKey(MASTER_KEY_ALIAS)
    }

    private fun keyset(name: String, parameters: Parameters): KeysetHandle {
        TinkConfig.register()
        val master = masterKey()
        val prefs = context.getSharedPreferences(KEYSET_PREFS, Context.MODE_PRIVATE)
        // The keyset name is the associated data, so the two keysets can't be swapped.
        val associatedData = name.toByteArray()

        prefs.getString(name, null)?.let { stored ->
            // Throws for anything not encrypted with our master key, including cleartext.
            return TinkProtoKeysetFormat.parseEncryptedKeyset(
                Base64.decode(stored, Base64.NO_WRAP),
                master,
                associatedData,
                RegistryConfiguration.get(),
            )
        }
        val handle = KeysetHandle.generateNew(parameters, RegistryConfiguration.get())
        val encrypted = TinkProtoKeysetFormat.serializeEncryptedKeyset(
            handle,
            master,
            associatedData,
            RegistryConfiguration.get(),
        )
        prefs.commitOrThrow { putString(name, Base64.encodeToString(encrypted, Base64.NO_WRAP)) }
        return handle
    }

    private fun masterKey(): Aead {
        if (!AndroidKeystore.hasKey(MASTER_KEY_ALIAS)) AndroidKeystore.generateNewAes256GcmKey(MASTER_KEY_ALIAS)
        return AndroidKeystore.getAead(MASTER_KEY_ALIAS)
    }

    internal companion object {
        const val MASTER_KEY_ALIAS = "prova_master_key"
        const val KEYSET_PREFS = "prova_keysets"
        const val AEAD_KEYSET = "aead_keyset"
        const val STREAMING_KEYSET = "streaming_aead_keyset"
    }
}

/** Registers the Tink primitives the app uses (idempotent). */
object TinkConfig {
    @Volatile private var registered = false

    fun register() {
        if (registered) return
        synchronized(this) {
            if (!registered) {
                AeadConfig.register()
                StreamingAeadConfig.register()
                registered = true
            }
        }
    }
}
