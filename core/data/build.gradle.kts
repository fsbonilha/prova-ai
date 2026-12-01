// Room database, repositories and "delete all my data" (design §4.3, §4.5, §7.1).
plugins {
    alias(libs.plugins.prova.android.library)
    alias(libs.plugins.prova.hilt)
}

android {
    namespace = "ai.prova.core.data"
    // Robolectric (Room tests) needs the merged manifest and resources.
    testOptions.unitTests.isIncludeAndroidResources = true
}

ksp {
    // Room schema history, checked in, for future migrations.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    api(project(":core:security"))
    api(project(":tryon:api"))

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(testFixtures(project(":core:security")))
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
