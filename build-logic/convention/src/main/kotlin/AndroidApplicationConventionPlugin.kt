import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import prova.buildlogic.configureAndroidCommon
import prova.buildlogic.configureDetekt
import prova.buildlogic.libs
import prova.buildlogic.pluginId
import prova.buildlogic.versionInt

class AndroidApplicationConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply(libs.pluginId("android-application"))
            extensions.configure<ApplicationExtension> {
                configureAndroidCommon(this)
                defaultConfig.targetSdk = libs.versionInt("targetSdk")
            }
            configureDetekt()
        }
    }
}
