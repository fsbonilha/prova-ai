// Deterministic fake provider for tests and UI development (design §4.2).
plugins {
    alias(libs.plugins.prova.android.library)
    alias(libs.plugins.prova.hilt)
}

android {
    namespace = "ai.prova.tryon.provider.fake"
}

dependencies {
    api(project(":tryon:api"))

    testImplementation(testFixtures(project(":tryon:api")))
}
