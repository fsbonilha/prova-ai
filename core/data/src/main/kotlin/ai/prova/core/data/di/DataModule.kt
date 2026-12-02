package ai.prova.core.data.di

import ai.prova.core.data.db.GarmentDao
import ai.prova.core.data.db.PersonPhotoDao
import ai.prova.core.data.db.ProvaDatabase
import ai.prova.core.data.db.TryOnJobDao
import ai.prova.core.data.repository.IdGenerator
import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): ProvaDatabase =
        Room.databaseBuilder(context, ProvaDatabase::class.java, ProvaDatabase.NAME).build()

    @Provides
    fun personPhotoDao(db: ProvaDatabase): PersonPhotoDao = db.personPhotoDao()

    @Provides
    fun garmentDao(db: ProvaDatabase): GarmentDao = db.garmentDao()

    @Provides
    fun tryOnJobDao(db: ProvaDatabase): TryOnJobDao = db.tryOnJobDao()

    @Provides
    fun clock(): Clock = Clock.systemUTC()

    @Provides
    fun idGenerator(): IdGenerator = IdGenerator.Random
}
