package ai.prova.core.data

import ai.prova.core.security.IoDispatcher
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Local app settings (no remote config in v1): provider choices for now (design §2.5, §5.2). */
@Singleton
class SettingsStore(
    private val prefs: SharedPreferences,
    private val io: CoroutineDispatcher,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        @IoDispatcher io: CoroutineDispatcher,
    ) : this(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), io)

    suspend fun selectedProvider(): String? = withContext(io) { prefs.getString(SELECTED, null) }

    suspend fun setSelectedProvider(id: String?) = withContext(io) {
        prefs.edit(commit = true) { if (id == null) remove(SELECTED) else putString(SELECTED, id) }
    }

    suspend fun fallbackProvider(): String? = withContext(io) { prefs.getString(FALLBACK, null) }

    suspend fun setFallbackProvider(id: String?) = withContext(io) {
        prefs.edit(commit = true) { if (id == null) remove(FALLBACK) else putString(FALLBACK, id) }
    }

    /** Back to defaults (part of "Delete all my data"). */
    suspend fun clear() = withContext(io) { prefs.edit(commit = true) { clear() } }

    private companion object {
        const val PREFS = "prova_settings"
        const val SELECTED = "selected_provider"
        const val FALLBACK = "fallback_provider"
    }
}
