// Android Keystore, encryption, SecretStore and the encrypted image store
// (design §4.5, §7.1, §7.3).
plugins {
    alias(libs.plugins.prova.android.library)
    alias(libs.plugins.prova.hilt)
}

android {
    namespace = "ai.prova.core.security"
    // Robolectric (SharedPreferences tests) needs the merged manifest and resources.
    testOptions.unitTests.isIncludeAndroidResources = true
    // InMemoryCryptoKeys: real encryption with in-memory keys for other modules' tests.
    testFixtures.enable = true
}

dependencies {
    api(libs.tink.android)
    api(libs.kotlinx.coroutines.core)
    implementation(libs.androidx.core.ktx)

    testFixturesImplementation(libs.tink.android)

    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)

    // KeystoreCryptoKeys needs a real Android Keystore (device or emulator).
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.truth)
}
