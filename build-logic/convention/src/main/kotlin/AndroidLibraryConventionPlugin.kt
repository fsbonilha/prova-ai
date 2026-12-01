import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import prova.buildlogic.configureAndroidCommon
import prova.buildlogic.configureAndroidMutationTesting
import prova.buildlogic.configureCoverage
import prova.buildlogic.configureDetekt
import prova.buildlogic.libs
import prova.buildlogic.pluginId

class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply(libs.pluginId("android-library"))
            extensions.configure<LibraryExtension> {
                configureAndroidCommon(this)
            }
            configureDetekt()
            configureCoverage(verifyTask = "koverVerifyDebug")
            configureAndroidMutationTesting()
        }
    }
}
