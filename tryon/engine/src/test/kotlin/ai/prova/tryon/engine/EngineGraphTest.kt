package ai.prova.tryon.engine

import ai.prova.tryon.api.ProviderId
import ai.prova.tryon.provider.fake.FakeTryOnProvider
import com.google.common.truth.Truth.assertThat
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.inject.Inject

/**
 * Resolves the real Hilt graph: providers contributed with `@IntoSet` by a provider
 * module (here the fake's FakeProviderModule) reach the registry, and the engine can be
 * injected. The app binds ProviderAvailability and RoutingPreferences; this test binds
 * them in [TestBindings].
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class EngineGraphTest {

    @get:Rule
    val hilt = HiltAndroidRule(this)

    @Inject
    lateinit var registry: ProviderRegistry

    @Inject
    lateinit var engine: TryOnEngine

    @Before
    fun inject() = hilt.inject()

    @Test
    fun providerModulesReachTheRegistry() = runTest {
        assertThat(registry.all.map { it.id }).containsExactly(FakeTryOnProvider.ID)
        assertThat(registry.usable().map { it.id }).containsExactly(FakeTryOnProvider.ID)
    }

    @Test
    fun engineRunsAgainstTheGraph() = runTest {
        val outcome = engine.run(request(), onAccepted = {})

        assertThat((outcome as EngineResult.Succeeded).providerId).isEqualTo(FakeTryOnProvider.ID)
    }

    @Module
    @InstallIn(SingletonComponent::class)
    object TestBindings {
        @Provides
        fun availability(): ProviderAvailability = SetAvailability(setOf(FakeTryOnProvider.ID))

        @Provides
        fun preferences(): RoutingPreferences = TestPreferences(selected = ProviderId("fake"))
    }
}
