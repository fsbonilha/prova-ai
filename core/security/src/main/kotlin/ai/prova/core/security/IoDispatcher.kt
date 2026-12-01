package ai.prova.core.security

import javax.inject.Qualifier

/** The dispatcher for disk and crypto work (Dispatchers.IO in the app). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher
