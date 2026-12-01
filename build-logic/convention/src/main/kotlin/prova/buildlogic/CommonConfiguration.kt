package prova.buildlogic

import com.android.build.api.dsl.CommonExtension
import com.android.build.api.dsl.Lint
import io.gitlab.arturbosch.detekt.extensions.DetektExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

private val JAVA_VERSION = JavaVersion.VERSION_17

/** Settings shared by every Android module (application and libraries). */
internal fun Project.configureAndroidCommon(android: CommonExtension) {
    android.compileSdk = libs.versionInt("compileSdk")
    android.compileSdkMinor = libs.versionInt("compileSdkMinor")
    android.defaultConfig.minSdk = libs.versionInt("minSdk")
    android.defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    android.compileOptions.sourceCompatibility = JAVA_VERSION
    android.compileOptions.targetCompatibility = JAVA_VERSION
    configureLint(android.lint)
    configureKotlinCompiler()
    addUnitTestDependencies()
}

internal fun Project.configureLint(lint: Lint) {
    lint.abortOnError = true
    lint.warningsAsErrors = true
    lint.checkTestSources = true
    lint.lintConfig = rootProject.file("config/lint/lint.xml")
}

internal fun Project.configureKotlinCompiler() {
    tasks.withType<KotlinJvmCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.fromTarget(JAVA_VERSION.toString()))
            allWarningsAsErrors.set(true)
        }
    }
}

internal fun Project.addUnitTestDependencies() {
    dependencies.add("testImplementation", libs.lib("junit"))
    dependencies.add("testImplementation", libs.lib("truth"))
    dependencies.add("testImplementation", libs.lib("kotlinx-coroutines-test"))
}

internal fun Project.configureDetekt() {
    pluginManager.apply(libs.pluginId("detekt"))
    extensions.configure<DetektExtension> {
        buildUponDefaultConfig = true
        parallel = true
        config.setFrom(rootProject.file("config/detekt/detekt.yml"))
        val sourceSets = listOf("main", "debug", "release", "test", "testFixtures", "androidTest")
        source.setFrom(sourceSets.flatMap { listOf("src/$it/kotlin", "src/$it/java") })
    }
    // The detekt CLI must run with the Kotlin compiler it was built against, not the
    // project's Kotlin version (which the Kotlin Gradle plugin aligns everywhere).
    val detektKotlin = libs.versionString("detektKotlin")
    configurations.matching { it.name == "detekt" }.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jetbrains.kotlin") {
                useVersion(detektKotlin)
            }
        }
    }
}
