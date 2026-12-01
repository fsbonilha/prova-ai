// PixelAPI adapter (design §5.3). All PixelAPI-specific code lives only in this module.
plugins {
    alias(libs.plugins.prova.android.library)
    alias(libs.plugins.prova.hilt)
}

android {
    namespace = "ai.prova.tryon.provider.pixelapi"
}

dependencies {
    implementation(project(":tryon:api"))
}
