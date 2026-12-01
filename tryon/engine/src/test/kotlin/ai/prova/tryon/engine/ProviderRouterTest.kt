package ai.prova.tryon.engine

import ai.prova.tryon.api.GarmentCategory
import ai.prova.tryon.api.ProviderId
import ai.prova.tryon.api.TryOnError
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test

class ProviderRouterTest {

    private val pixelApi = fake(PIXELAPI)
    private val second = fake(SECOND)
    private val third = fake(THIRD)

    private fun router(
        selected: ProviderId? = null,
        fallback: ProviderId? = null,
        configured: Set<ProviderId> = setOf(PIXELAPI, SECOND, THIRD),
        providers: List<CountingProvider> = listOf(pixelApi, second, third),
    ) = ProviderRouter(
        ProviderRegistry(providers.toSet(), SetAvailability(configured)),
        TestPreferences(selected, fallback),
    )

    @Test
    fun noSelection_usesPixelApiByDefault() = runTest {
        assertThat(router().route(request())).isEqualTo(Route.Ready(pixelApi, fallback = null))
    }

    @Test
    fun selectedProvider_isPrimary() = runTest {
        assertThat(router(selected = SECOND).route(request())).isEqualTo(Route.Ready(second, fallback = null))
    }

    @Test
    fun configuredFallback_isAdded() = runTest {
        assertThat(router(selected = SECOND, fallback = PIXELAPI).route(request()))
            .isEqualTo(Route.Ready(second, pixelApi))
    }

    @Test
    fun fallbackSameAsSelected_isIgnored() = runTest {
        assertThat(router(selected = SECOND, fallback = SECOND).route(request()))
            .isEqualTo(Route.Ready(second, fallback = null))
    }

    @Test
    fun providerWithoutKey_isNotUsed() = runTest {
        val route = router(selected = SECOND, fallback = PIXELAPI, configured = setOf(PIXELAPI, THIRD)).route(request())

        assertThat(route).isEqualTo(Route.Ready(pixelApi, fallback = null))
    }

    @Test
    fun selectedCannotHandleCategory_fallbackRunsTheJob() = runTest {
        val topsOnly = fake(SECOND, categories = setOf(GarmentCategory.TOP))
        val route = router(selected = SECOND, fallback = PIXELAPI, providers = listOf(pixelApi, topsOnly))
            .route(request(category = GarmentCategory.DRESS))

        assertThat(route).isEqualTo(Route.Ready(pixelApi, fallback = null))
    }

    @Test
    fun tooManyGarments_filtersProviderOut() = runTest {
        // Every fake handles one garment per call.
        val route = router().route(request(garments = 2))

        assertThat(route).isEqualTo(Route.Unavailable(TryOnError.UNSUPPORTED_CATEGORY))
    }

    @Test
    fun providerTheUserDidNotChoose_isNeverUsed() = runTest {
        // THIRD is set up and capable, but it is neither selected nor the fallback.
        val route = router(selected = PIXELAPI, configured = setOf(THIRD)).route(request())

        assertThat(route).isEqualTo(Route.Unavailable(TryOnError.AUTH_FAILED))
    }

    @Test
    fun selectedProviderNotInBuild_isUnavailable() = runTest {
        val route = router(selected = ProviderId("gone"), providers = listOf(second)).route(request())

        assertThat(route).isEqualTo(Route.Unavailable(TryOnError.PROVIDER_UNAVAILABLE))
    }

    @Test
    fun chosenProviderCannotHandleJob_isUnsupported() = runTest {
        val topsOnly = fake(PIXELAPI, categories = setOf(GarmentCategory.TOP))
        val route = router(providers = listOf(topsOnly)).route(request(category = GarmentCategory.BOTTOM))

        assertThat(route).isEqualTo(Route.Unavailable(TryOnError.UNSUPPORTED_CATEGORY))
    }

    @Test
    fun registry_rejectsDuplicateIds() {
        assertThrows(IllegalArgumentException::class.java) {
            ProviderRegistry(setOf(fake(SECOND), fake(SECOND)), availability(emptySet()))
        }
    }

    @Test
    fun registry_usableListsOnlyConfiguredProviders() = runTest {
        // Given out of order: Settings lists providers in a stable, sorted order.
        val registry = ProviderRegistry(setOf(third, second, pixelApi), availability(setOf(SECOND)))

        assertThat(registry.all.map { it.id }).containsExactly(PIXELAPI, SECOND, THIRD).inOrder()
        assertThat(registry.usable()).containsExactly(second)
        assertThat(registry.find(THIRD)).isEqualTo(third)
    }

    @Test
    fun defaultProvider_isPixelApi() {
        // Design §5.2: PixelAPI is used when the user never picked a provider.
        assertThat(ProviderRouter.DEFAULT_PROVIDER).isEqualTo(ProviderId("pixelapi"))
    }
}
