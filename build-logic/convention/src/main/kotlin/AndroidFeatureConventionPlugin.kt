import org.gradle.api.Plugin
import org.gradle.api.Project
import prova.buildlogic.lib
import prova.buildlogic.libs
import prova.buildlogic.pluginId

/**
 * A `:feature:*` module: Android library + Compose + Hilt.
 * Feature modules depend on `:tryon:api` and core modules only, never on a provider module
 * (design §4.2).
 */
class AndroidFeatureConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply(libs.pluginId("prova-android-library"))
            pluginManager.apply(libs.pluginId("prova-android-compose"))
            pluginManager.apply(libs.pluginId("prova-hilt"))

            dependencies.add("implementation", dependencies.project(mapOf("path" to ":core:ui")))
            dependencies.add("implementation", dependencies.project(mapOf("path" to ":tryon:api")))
            dependencies.add("implementation", libs.lib("androidx-lifecycle-runtime-compose"))
            dependencies.add("implementation", libs.lib("androidx-lifecycle-viewmodel-compose"))
            dependencies.add("implementation", libs.lib("androidx-hilt-lifecycle-viewmodel-compose"))
        }
    }
}
