// ProviderRegistry, ProviderRouter, retries and fallback (design §5.2), and the
// background TryOnWorker (design §4.6).
plugins {
    alias(libs.plugins.prova.android.library)
    alias(libs.plugins.prova.hilt)
}

android {
    namespace = "ai.prova.tryon.engine"
    // Robolectric (Hilt graph, worker and image tests) needs the merged manifest and resources.
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    api(project(":tryon:api"))
    implementation(project(":core:data"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    // Tests use the deterministic fake; production code never depends on a provider.
    testImplementation(project(":tryon:provider-fake"))
    testImplementation(testFixtures(project(":core:data")))
    testImplementation(testFixtures(project(":core:security")))
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.androidx.test.runner) // @SdkSuppress (for Lint)
    testImplementation(libs.hilt.android.testing)
    kspTest(libs.hilt.compiler)
}
