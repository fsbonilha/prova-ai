// Room database, encrypted image store and repositories (design §4.3, §4.5).
plugins {
    alias(libs.plugins.prova.android.library)
    alias(libs.plugins.prova.hilt)
}

android {
    namespace = "ai.prova.core.data"
}

dependencies {
    implementation(project(":core:security"))
}
