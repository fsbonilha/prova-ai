package ai.prova.app

import ai.prova.tryon.engine.work.ResourceNotificationTexts
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The try-on notification texts come from the resources merged into the app, and stay
 * generic: nothing about the photo, garment or error shows on the lock screen.
 * (Here rather than in :tryon:engine: PIT runs that module's tests without resources.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class) // No Hilt graph needed here.
class NotificationTextsTest {

    private val texts = ResourceNotificationTexts(ApplicationProvider.getApplicationContext())

    @Test
    fun textsAreGeneric() {
        assertThat(texts.channelName).isEqualTo("Try-on results")
        assertThat(texts.title).isEqualTo("Prova AI")
        assertThat(texts.ready).isEqualTo("Your try-on is ready")
        assertThat(texts.failed).isEqualTo("Your try-on could not be finished")
    }
}
