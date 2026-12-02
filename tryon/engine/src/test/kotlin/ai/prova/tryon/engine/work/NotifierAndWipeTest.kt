package ai.prova.tryon.engine.work

import ai.prova.tryon.engine.R
import androidx.test.filters.SdkSuppress
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf


@RunWith(RobolectricTestRunner::class)
class NotifierAndWipeTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val notifications get() = shadowOf(context.getSystemService(NotificationManager::class.java))

    @Test
    // Icon.resId needs API 28. Robolectric always runs SDK 35 here, so this only tells Lint.
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.P)
    fun notification_isGenericAndPrivate() {
        shadowOf(context as Application).grantPermissions(POST_NOTIFICATIONS)

        LocalTryOnNotifier(context, FixedTexts).notifyFinished("job-1", succeeded = true)

        val posted = notifications.allNotifications.single()
        assertThat(posted.extras.getString(Notification.EXTRA_TITLE)).isEqualTo(FixedTexts.title)
        assertThat(posted.extras.getString(Notification.EXTRA_TEXT)).isEqualTo(FixedTexts.ready)
        assertThat(posted.visibility).isEqualTo(Notification.VISIBILITY_PRIVATE)
        assertThat(posted.smallIcon.resId).isEqualTo(R.drawable.ic_stat_tryon)
    }

    @Test
    fun withoutPermission_nothingIsPosted() {
        // Robolectric runs SDK 35, where POST_NOTIFICATIONS is a runtime permission.
        shadowOf(context as Application).denyPermissions(POST_NOTIFICATIONS)

        LocalTryOnNotifier(context, FixedTexts).notifyFinished("job-1", succeeded = false)

        assertThat(notifications.allNotifications).isEmpty()
    }

    @Test
    fun failedJob_showsTheFailureText() {
        shadowOf(context as Application).grantPermissions(POST_NOTIFICATIONS)

        LocalTryOnNotifier(context, FixedTexts).notifyFinished("job-2", succeeded = false)

        val posted = notifications.allNotifications.single()
        assertThat(posted.extras.getString(Notification.EXTRA_TEXT)).isEqualTo(FixedTexts.failed)
    }

    /**
     * Fixed texts: PIT runs these tests without the module's Android resources loaded. The
     * real resource texts are tested in :app (NotificationTextsTest).
     */
    private object FixedTexts : NotificationTexts {
        override val channelName = "Results"
        override val title = "Prova AI"
        override val ready = "Ready"
        override val failed = "Failed"
    }

    @Test
    fun beforeWipe_cancelsAllTryOnWork() = runTest {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        val workManager = WorkManager.getInstance(context)
        TryOnScheduler(workManager).enqueue("job-1")
        TryOnScheduler(workManager).enqueue("job-2")

        CancelTryOnsBeforeWipe(workManager).beforeWipe()

        val states = workManager.getWorkInfosByTag(TryOnScheduler.TAG).get().map { it.state }
        assertThat(states).containsExactly(WorkInfo.State.CANCELLED, WorkInfo.State.CANCELLED)
    }
}

/** The permission's name (the Manifest constant needs API 33; tests run on SDK 35). */
private const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
