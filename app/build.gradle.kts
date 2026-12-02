// Entry point, navigation and DI wiring. The only module that knows which provider
// modules are in the build (design §4.2).
plugins {
    alias(libs.plugins.prova.android.application)
    alias(libs.plugins.prova.android.compose)
    alias(libs.plugins.prova.hilt)
}

android {
    namespace = "ai.prova.app"
    // Robolectric (wiring tests) needs the merged manifest and resources.
    testOptions.unitTests.isIncludeAndroidResources = true

    defaultConfig {
        applicationId = "ai.prova.app"
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}

dependencies {
    implementation(project(":core:ui"))
    implementation(project(":core:data"))
    implementation(project(":core:ml"))
    implementation(project(":core:security"))

    implementation(project(":tryon:api"))
    implementation(project(":tryon:engine"))
    implementation(project(":tryon:provider-pixelapi"))
    // The fake provider is for development only; release builds don't contain it.
    debugImplementation(project(":tryon:provider-fake"))

    implementation(project(":feature:onboarding"))
    implementation(project(":feature:capture"))
    implementation(project(":feature:wardrobe"))
    implementation(project(":feature:tryon"))
    implementation(project(":feature:settings"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    testImplementation(testFixtures(project(":core:data")))
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
