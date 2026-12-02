package ai.prova.tryon.engine.di

import ai.prova.core.data.DataWipeHook
import ai.prova.tryon.engine.work.CancelTryOnsBeforeWipe
import ai.prova.tryon.engine.work.JobRunner
import ai.prova.tryon.engine.work.LocalTryOnNotifier
import ai.prova.tryon.engine.work.NotificationTexts
import ai.prova.tryon.engine.work.ResourceNotificationTexts
import ai.prova.tryon.engine.work.TryOnJobRunner
import ai.prova.tryon.engine.work.TryOnNotifier
import android.content.Context
import androidx.work.WorkManager
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

@Module
@InstallIn(SingletonComponent::class)
abstract class WorkModule {
    @Binds
    abstract fun jobRunner(impl: TryOnJobRunner): JobRunner

    @Binds
    abstract fun notifier(impl: LocalTryOnNotifier): TryOnNotifier

    @Binds
    abstract fun notificationTexts(impl: ResourceNotificationTexts): NotificationTexts

    @Binds
    @IntoSet
    abstract fun cancelTryOnsBeforeWipe(impl: CancelTryOnsBeforeWipe): DataWipeHook

    companion object {
        @Provides
        fun workManager(@ApplicationContext context: Context): WorkManager = WorkManager.getInstance(context)
    }
}
