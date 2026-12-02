package ai.prova.app.di

import ai.prova.core.data.testing.DataTestHarness
import android.app.Application
import ai.prova.core.security.SecretNames
import ai.prova.tryon.api.ProviderId
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class) // No Hilt graph needed here.
class TryOnWiringTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val data by lazy { DataTestHarness(tmp.root) }

    @After
    fun close() = data.close()

    @Test
    fun providerIsSetUp_onlyWhenItsKeyIsStored() = runTest {
        val availability = KeyedProviderAvailability(data.secrets)
        val pixelApi = ProviderId("pixelapi")

        assertThat(availability.isConfigured(pixelApi)).isFalse()
        data.secrets.put(SecretNames.providerApiKey("pixelapi"), "sk-test")
        assertThat(availability.isConfigured(pixelApi)).isTrue()
        assertThat(availability.isConfigured(ProviderId("other"))).isFalse()
    }

    @Test
    fun fakeProvider_needsNoKey() = runTest {
        assertThat(KeyedProviderAvailability(data.secrets).isConfigured(ProviderId("fake"))).isTrue()
    }

    @Test
    fun routingPreferences_readTheSettings() = runTest {
        val preferences = SettingsRoutingPreferences(data.settings)
        assertThat(preferences.selectedProvider()).isNull()

        data.settings.setSelectedProvider("pixelapi")
        data.settings.setFallbackProvider("fake")

        assertThat(preferences.selectedProvider()).isEqualTo(ProviderId("pixelapi"))
        assertThat(preferences.fallbackProvider()).isEqualTo(ProviderId("fake"))
    }
}
