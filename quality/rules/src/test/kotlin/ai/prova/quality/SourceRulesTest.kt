package ai.prova.quality

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** Rules from CLAUDE.md and design §4–§7, checked on production Kotlin sources. */
class SourceRulesTest {

    /** Production code lines, without comments (KDoc may mention anything). */
    private val mainLines: List<Line> = Repo.mainKotlinFiles().flatMap(Repo::lines)
        .filterNot { COMMENT_LINE.containsMatchIn(it.text) }
        .map { it.copy(text = it.text.replace(TRAILING_COMMENT, "")) }

    private fun Line.module(): String = Repo.modulePath(file)

    private fun Line.inProviderModule(): Boolean = module().startsWith(":tryon:provider-")

    @Test
    fun networkLibraries_areUsedOnlyByProviderAdapters() {
        val violations = mainLines.filter { NETWORK_IMPORT.containsMatchIn(it.text) && !it.inProviderModule() }
        assertWithMessage("OkHttp/Retrofit are used only inside :tryon:provider-* (design §4.1)")
            .that(violations).isEmpty()
    }

    @Test
    fun providerCode_isImportedOnlyByAppAndProviders() {
        val violations = mainLines.filter {
            PROVIDER_IMPORT.containsMatchIn(it.text) && it.module() != ":app" && !it.inProviderModule()
        }
        assertWithMessage("Only :app knows which provider modules exist (design §4.2)").that(violations).isEmpty()
    }

    @Test
    fun networkEndpoints_liveOnlyInProviderAdapters() {
        val violations = mainLines.filter { URL.containsMatchIn(it.text) && !it.inProviderModule() }
        assertWithMessage("Vendor URLs and endpoints live only in their :tryon:provider-* module (design §5)")
            .that(violations).isEmpty()
    }

    @Test
    fun onlyProviderModules_implementTryOnProvider() {
        val violations = mainLines.filter { IMPLEMENTS_PROVIDER.containsMatchIn(it.text) && !it.inProviderModule() }
        assertWithMessage("TryOnProvider implementations are adapters in :tryon:provider-* (design §5.4)")
            .that(violations).isEmpty()
    }

    @Test
    fun productionCode_doesNotPrintToStdout() {
        val violations = mainLines.filter { PRINT_CALL.containsMatchIn(it.text) }
        assertWithMessage("No print/println in production code").that(violations).isEmpty()
    }

    @Test
    fun logs_neverMentionImagesPathsOrKeys() {
        val violations = mainLines.filter {
            LOG_CALL.containsMatchIn(it.text) && SENSITIVE_WORD.containsMatchIn(it.text)
        }
        assertWithMessage("Never log image bytes, photo file paths or API keys (CLAUDE.md security rules)")
            .that(violations).isEmpty()
    }

    private companion object {
        val NETWORK_IMPORT = Regex("""^\s*import\s+(okhttp3|retrofit2)\.""")
        val PROVIDER_IMPORT = Regex("""^\s*import\s+ai\.prova\.tryon\.provider\.""")
        val COMMENT_LINE = Regex("""^\s*(//|/\*|\*)""")
        val TRAILING_COMMENT = Regex("""\s//\s.*$""")
        val URL = Regex("""https?://""", RegexOption.IGNORE_CASE)

        // class Name<T>(constructor params, one level of nested parentheses) : Supertypes
        val IMPLEMENTS_PROVIDER = Regex(
            """\b(class|object)\s+\w+(\s*<[^>]*>)?(\s*\((?:[^()]|\([^()]*\))*\))?\s*:\s*[^{=]*\bTryOnProvider\b""",
        )
        val PRINT_CALL = Regex("""(^|[^\w.])(print|println)\s*\(""")
        val LOG_CALL = Regex("""\b(Log\.[vdiwe]|Log\.wtf|Timber\.\w+)\s*\(""")
        val SENSITIVE_WORD = Regex("bytes|byteArray|path|file|uri|key|token|secret|bearer", RegexOption.IGNORE_CASE)
    }
}
