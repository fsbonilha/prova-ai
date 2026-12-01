// Generic try-on contract (design §5.1). Pure Kotlin: no Android and no vendor code.
plugins {
    alias(libs.plugins.prova.jvm.library)
    `java-test-fixtures`
}

dependencies {
    api(libs.kotlinx.coroutines.core)

    // Shared provider contract suite (design §5.4), used by every adapter's tests.
    testFixturesApi(libs.junit)
    testFixturesApi(libs.kotlinx.coroutines.test)
    testFixturesImplementation(libs.truth)
}
