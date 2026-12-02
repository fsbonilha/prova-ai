package ai.prova.core.security

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.crypto.tink.Aead
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.aead.PredefinedAeadParameters
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.GeneralSecurityException

/**
 * The keyset logic of [KeystoreCryptoKeys] with an in-memory master key (the Keystore
 * itself is covered by the on-device KeystoreCryptoKeysTest).
 */
@RunWith(RobolectricTestRunner::class)
class KeystoreCryptoKeysJvmTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs get() = context.getSharedPreferences(KeystoreCryptoKeys.KEYSET_PREFS, Context.MODE_PRIVATE)
    private val master = InMemoryMasterKey()

    @Before
    fun register() = TinkConfig.register()

    @Test
    fun keysPersist_acrossInstances() {
        val ciphertext = KeystoreCryptoKeys(context, master).aead().encrypt("sk".toByteArray(), ByteArray(0))

        val again = KeystoreCryptoKeys(context, master).aead().decrypt(ciphertext, ByteArray(0))

        assertThat(String(again)).isEqualTo("sk")
    }

    @Test
    fun primitivesAreCreatedOnce() {
        val keys = KeystoreCryptoKeys(context, master)

        assertThat(keys.aead()).isSameInstanceAs(keys.aead())
        assertThat(keys.streamingAead()).isSameInstanceAs(keys.streamingAead())
    }

    @Test
    fun storedKeysets_areEncryptedWithTheMasterKey() {
        val keys = KeystoreCryptoKeys(context, master)
        keys.aead()
        keys.streamingAead()

        for (name in listOf(KeystoreCryptoKeys.AEAD_KEYSET, KeystoreCryptoKeys.STREAMING_KEYSET)) {
            val stored = Base64.decode(prefs.getString(name, null), Base64.NO_WRAP)
            assertThrows(GeneralSecurityException::class.java) {
                TinkProtoKeysetFormat.parseKeyset(stored, InsecureSecretKeyAccess.get(), RegistryConfiguration.get())
            }
        }
    }

    @Test
    fun cleartextKeysetOnDisk_isRejected() {
        val cleartext = TinkProtoKeysetFormat.serializeKeyset(
            KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM, RegistryConfiguration.get()),
            InsecureSecretKeyAccess.get(),
            RegistryConfiguration.get(),
        )
        prefs.edit(commit = true) {
            putString(KeystoreCryptoKeys.AEAD_KEYSET, Base64.encodeToString(cleartext, Base64.NO_WRAP))
        }

        assertThrows(GeneralSecurityException::class.java) { KeystoreCryptoKeys(context, master).aead() }
    }

    @Test
    fun keysetsFromAnotherMasterKey_areRejected() {
        KeystoreCryptoKeys(context, master).aead()

        assertThrows(GeneralSecurityException::class.java) { KeystoreCryptoKeys(context, InMemoryMasterKey()).aead() }
    }

    @Test
    fun masterKeyFailure_failsInsteadOfFallingBack() {
        val broken = object : MasterKey {
            override fun aead(): Aead = throw GeneralSecurityException("keystore unavailable")
            override fun delete() = Unit
        }

        assertThrows(GeneralSecurityException::class.java) { KeystoreCryptoKeys(context, broken).aead() }
        assertThat(prefs.all).isEmpty()
    }

    @Test
    fun destroy_removesKeysetsAndMasterKey_andOldDataIsUnreadable() {
        val keys = KeystoreCryptoKeys(context, master)
        val ciphertext = keys.aead().encrypt("sk".toByteArray(), ByteArray(0))

        keys.destroy()

        assertThat(prefs.all).isEmpty()
        assertThat(master.deleted).isTrue()
        assertThrows(GeneralSecurityException::class.java) { keys.aead().decrypt(ciphertext, ByteArray(0)) }
    }

    /** A master key held in memory; [delete] replaces it, as deleting a Keystore key would. */
    private class InMemoryMasterKey : MasterKey {
        private var key: Aead = newKey()
        var deleted = false
            private set

        override fun aead(): Aead = key

        override fun delete() {
            deleted = true
            key = newKey()
        }

        private fun newKey(): Aead {
            TinkConfig.register()
            return KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM, RegistryConfiguration.get())
                .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        }
    }
}
