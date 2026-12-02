import com.android.build.api.dsl.Lint
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.kotlin.dsl.configure
import prova.buildlogic.addUnitTestDependencies
import prova.buildlogic.configureCoverage
import prova.buildlogic.configureDetekt
import prova.buildlogic.configureKotlinCompiler
import prova.buildlogic.configureLint
import prova.buildlogic.configureMutationTesting
import prova.buildlogic.libs
import prova.buildlogic.pluginId

/** A pure Kotlin/JVM module with no Android dependencies (for example `:tryon:api`). */
class JvmLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply(libs.pluginId("kotlin-jvm"))
            pluginManager.apply(libs.pluginId("android-lint"))
            extensions.configure<JavaPluginExtension> {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            extensions.configure<Lint> { configureLint(this) }
            configureKotlinCompiler()
            addUnitTestDependencies()
            configureDetekt()
            configureCoverage(verifyTask = "koverVerify")
            configureMutationTesting()
        }
    }
}
