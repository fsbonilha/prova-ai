package ai.prova.core.security

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Small secrets such as provider API keys (design §7.3). Values are encrypted at rest;
 * they never go in code, resources, BuildConfig or logs.
 */
interface SecretStore {
    suspend fun get(name: String): String?
    suspend fun put(name: String, value: String)
    suspend fun remove(name: String)

    /** Removes every secret. */
    suspend fun clear()
}

/**
 * [SecretStore] in private SharedPreferences. Each value is encrypted with AEAD, using
 * its name as associated data, so a ciphertext copied under another name won't decrypt.
 */
@Singleton
class EncryptedSecretStore(
    private val prefs: SharedPreferences,
    private val keys: CryptoKeys,
    private val io: CoroutineDispatcher,
) : SecretStore {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        keys: CryptoKeys,
        @IoDispatcher io: CoroutineDispatcher,
    ) : this(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), keys, io)

    override suspend fun get(name: String): String? = withContext(io) {
        prefs.getString(name, null)?.let { stored ->
            val plaintext = keys.aead().decrypt(Base64.decode(stored, Base64.NO_WRAP), name.toByteArray())
            String(plaintext, Charsets.UTF_8)
        }
    }

    override suspend fun put(name: String, value: String) = withContext(io) {
        val ciphertext = keys.aead().encrypt(value.toByteArray(Charsets.UTF_8), name.toByteArray())
        prefs.commitOrThrow { putString(name, Base64.encodeToString(ciphertext, Base64.NO_WRAP)) }
    }

    override suspend fun remove(name: String) = withContext(io) {
        prefs.commitOrThrow { remove(name) }
    }

    override suspend fun clear() = withContext(io) {
        prefs.commitOrThrow { clear() }
    }

    private companion object {
        const val PREFS = "prova_secrets"
    }
}

/**
 * Writes synchronously (commit, not apply: the change must be on disk before we return,
 * e.g. for "Delete all my data") and fails loudly if it couldn't be written.
 */
fun SharedPreferences.commitOrThrow(change: SharedPreferences.Editor.() -> Unit) {
    val editor = edit()
    editor.change()
    if (!editor.commit()) throw IOException("Could not save to disk")
}
