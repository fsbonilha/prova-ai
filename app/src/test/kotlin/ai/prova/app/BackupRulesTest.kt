package ai.prova.app

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * App data never leaves the device through backup or device transfer (design §4.5, §7.1,
 * CLAUDE.md). Checks the manifest and both rule files, so a later edit can't quietly
 * re-enable backup.
 */
class BackupRulesTest {

    private val android = "http://schemas.android.com/apk/res/android"

    private fun parse(path: String): Element {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(File(path)).documentElement
    }

    private fun Element.children(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    @Test
    fun manifest_disablesBackupAndPointsToRules() {
        val application = parse("src/main/AndroidManifest.xml").children("application").single()

        assertThat(application.getAttributeNS(android, "allowBackup")).isEqualTo("false")
        assertThat(application.getAttributeNS(android, "dataExtractionRules")).isEqualTo("@xml/data_extraction_rules")
        assertThat(application.getAttributeNS(android, "fullBackupContent")).isEqualTo("@xml/full_backup_content")
    }

    @Test
    fun dataExtractionRules_excludeEveryDomainFromCloudAndTransfer() {
        val rules = parse("src/main/res/xml/data_extraction_rules.xml")
        val domains = setOf(
            "root", "file", "database", "sharedpref", "external",
            "device_root", "device_file", "device_database", "device_sharedpref",
        )

        for (section in listOf("cloud-backup", "device-transfer")) {
            val element = rules.children(section).single()
            assertThat(element.children("include")).isEmpty()
            val excluded = element.children("exclude").filter { it.getAttribute("path") == "." }
            assertThat(excluded.map { it.getAttribute("domain") }.toSet()).isEqualTo(domains)
        }
    }

    @Test
    fun fullBackupContent_excludesEveryDomain() {
        val rules = parse("src/main/res/xml/full_backup_content.xml")

        assertThat(rules.children("include")).isEmpty()
        val excluded = rules.children("exclude").filter { it.getAttribute("path") == "." }
        assertThat(excluded.map { it.getAttribute("domain") }.toSet())
            .isEqualTo(setOf("root", "file", "database", "sharedpref", "external"))
    }
}
