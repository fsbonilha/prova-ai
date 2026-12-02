package ai.prova.core.security

import ai.prova.core.security.testing.InMemoryCryptoKeys
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.lang.reflect.Proxy
import java.security.GeneralSecurityException

@RunWith(RobolectricTestRunner::class)
class EncryptedSecretStoreTest {

    private val prefs = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("test_secrets", Context.MODE_PRIVATE)
    private val keys = InMemoryCryptoKeys()
    private val store = EncryptedSecretStore(prefs, keys, Dispatchers.Unconfined)

    @Test
    fun putThenGet_roundTrips() = runTest {
        store.put("pixelapi", "sk-test-123")

        assertThat(store.get("pixelapi")).isEqualTo("sk-test-123")
        assertThat(store.get("missing")).isNull()
    }

    @Test
    fun valueIsNotStoredInTheClear() = runTest {
        store.put("pixelapi", "sk-test-123")

        val raw = prefs.all.values.joinToString()
        assertThat(raw).doesNotContain("sk-test-123")
    }

    @Test
    fun ciphertextMovedToAnotherName_doesNotDecrypt() = runTest {
        store.put("pixelapi", "sk-test-123")
        prefs.edit(commit = true) { putString("other", prefs.getString("pixelapi", null)) }

        assertThrows(GeneralSecurityException::class.java) { kotlinx.coroutines.runBlocking { store.get("other") } }
    }

    @Test
    fun removeAndClear() = runTest {
        store.put("a", "1")
        store.put("b", "2")

        store.remove("a")
        assertThat(store.get("a")).isNull()
        assertThat(store.get("b")).isEqualTo("2")

        store.clear()
        assertThat(store.get("b")).isNull()
        assertThat(prefs.all).isEmpty()
    }

    @Test
    fun writeThatDoesNotReachTheDisk_failsLoudly() = runTest {
        // A commit that fails must not look like success (e.g. "Delete all my data").
        val store = EncryptedSecretStore(prefsWhoseCommitFails(), keys, Dispatchers.Unconfined)

        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { store.put("pixelapi", "sk") } }
        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { store.clear() } }
    }

    /** SharedPreferences whose editor accepts every change but fails to commit. */
    private fun prefsWhoseCommitFails(): SharedPreferences {
        val loader = javaClass.classLoader
        lateinit var editor: SharedPreferences.Editor
        editor = Proxy.newProxyInstance(loader, arrayOf(SharedPreferences.Editor::class.java)) { _, method, _ ->
            if (method.name == "commit") false else editor
        } as SharedPreferences.Editor
        return Proxy.newProxyInstance(loader, arrayOf(SharedPreferences::class.java)) { _, method, _ ->
            if (method.name == "edit") editor else error("not used: ${method.name}")
        } as SharedPreferences
    }

    @Test
    fun afterKeysDestroyed_oldValuesCannotBeRead() = runTest {
        store.put("pixelapi", "sk-test-123")

        keys.destroy()

        assertThrows(GeneralSecurityException::class.java) { kotlinx.coroutines.runBlocking { store.get("pixelapi") } }
    }
}
