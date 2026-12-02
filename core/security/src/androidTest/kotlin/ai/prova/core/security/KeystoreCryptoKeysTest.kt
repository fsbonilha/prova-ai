package ai.prova.core.security

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.aead.PredefinedAeadParameters
import com.google.crypto.tink.integration.android.AndroidKeystore
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.GeneralSecurityException

/**
 * Runs on a device or emulator: the Android Keystore isn't available in JVM tests.
 * Run with `./gradlew :core:security:connectedDebugAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class KeystoreCryptoKeysTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun newKeys() = KeystoreCryptoKeys(context, AndroidKeystoreMasterKey())
    private val keys = newKeys()
    private val prefs get() = context.getSharedPreferences(KeystoreCryptoKeys.KEYSET_PREFS, Context.MODE_PRIVATE)

    @Before
    fun start() = keys.destroy()

    @After
    fun cleanUp() = keys.destroy()

    @Test
    fun aeadRoundTrips_andSurvivesNewInstance() {
        val ciphertext = keys.aead().encrypt("sk-test".toByteArray(), "pixelapi".toByteArray())

        val again = newKeys().aead().decrypt(ciphertext, "pixelapi".toByteArray())

        assertThat(String(again)).isEqualTo("sk-test")
    }

    @Test
    fun storedKeysetsAreEncryptedWithTheKeystoreMasterKey() {
        keys.aead()
        keys.streamingAead()

        for (name in listOf(KeystoreCryptoKeys.AEAD_KEYSET, KeystoreCryptoKeys.STREAMING_KEYSET)) {
            val stored = Base64.decode(prefs.getString(name, null), Base64.NO_WRAP)
            val config = RegistryConfiguration.get()
            assertThrows(GeneralSecurityException::class.java) {
                TinkProtoKeysetFormat.parseKeyset(stored, InsecureSecretKeyAccess.get(), config)
            }
            val master = AndroidKeystore.getAead(AndroidKeystoreMasterKey.ALIAS)
            // Must not throw.
            TinkProtoKeysetFormat.parseEncryptedKeyset(stored, master, name.toByteArray(), config)
        }
    }

    @Test
    fun cleartextKeysetOnDisk_isRejected() {
        TinkConfig.register()
        val cleartext = TinkProtoKeysetFormat.serializeKeyset(
            KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM, RegistryConfiguration.get()),
            InsecureSecretKeyAccess.get(),
            RegistryConfiguration.get(),
        )
        prefs.edit(commit = true) {
            putString(KeystoreCryptoKeys.AEAD_KEYSET, Base64.encodeToString(cleartext, Base64.NO_WRAP))
        }

        assertThrows(GeneralSecurityException::class.java) { newKeys().aead() }
    }

    @Test
    fun destroy_makesOldDataUnreadable_andRemovesTheMasterKey() {
        val ciphertext = keys.aead().encrypt("sk-test".toByteArray(), ByteArray(0))

        keys.destroy()

        assertThat(AndroidKeystore.hasKey(AndroidKeystoreMasterKey.ALIAS)).isFalse()
        assertThat(prefs.all).isEmpty()
        assertThrows(GeneralSecurityException::class.java) {
            newKeys().aead().decrypt(ciphertext, ByteArray(0))
        }
    }
}
