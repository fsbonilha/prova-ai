// ProviderRegistry, ProviderRouter, retries and fallback (design §5.2); TryOnWorker in M6.
plugins {
    alias(libs.plugins.prova.android.library)
    alias(libs.plugins.prova.hilt)
}

android {
    namespace = "ai.prova.tryon.engine"
    // Robolectric (Hilt graph test) needs the merged manifest and resources.
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    api(project(":tryon:api"))

    // Tests use the deterministic fake; production code never depends on a provider.
    testImplementation(project(":tryon:provider-fake"))
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.hilt.android.testing)
    kspTest(libs.hilt.compiler)
}
