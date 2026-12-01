// ProviderRegistry, ProviderRouter, TryOnWorker, retries and fallback (design §5.2, §4.6).
plugins {
    alias(libs.plugins.prova.android.library)
    alias(libs.plugins.prova.hilt)
}

android {
    namespace = "ai.prova.tryon.engine"
}

dependencies {
    api(project(":tryon:api"))
}
