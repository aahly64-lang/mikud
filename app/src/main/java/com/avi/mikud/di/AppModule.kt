package com.avi.mikud.di

import android.content.Context
import androidx.room.Room
import com.avi.mikud.data.db.AppDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton
    fun db(@ApplicationContext ctx: Context): AppDatabase =
        Room.databaseBuilder(ctx, AppDatabase::class.java, "mikud.db").build()

    @Provides fun profileDao(db: AppDatabase) = db.profiles()
    @Provides fun eventDao(db: AppDatabase) = db.events()
    @Provides fun usageDao(db: AppDatabase) = db.usage()
    @Provides fun focusDao(db: AppDatabase) = db.focus()
    @Provides fun miscDao(db: AppDatabase) = db.misc()
}
