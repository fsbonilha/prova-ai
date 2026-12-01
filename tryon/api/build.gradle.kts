// Generic try-on contract (design §5.1). Pure Kotlin: no Android and no vendor code.
plugins {
    alias(libs.plugins.prova.jvm.library)
    `java-test-fixtures`
}

dependencies {
    api(libs.kotlinx.coroutines.core)
}
