package com.prince.clearit.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.prince.clearit.BuildConfig
import com.prince.clearit.data.db.ClearitDatabase
import com.prince.clearit.data.db.ReaderDao
import com.prince.clearit.data.db.HashCacheDao
import com.prince.clearit.data.db.TrashDao
import com.prince.clearit.core.hash.FileHasherImpl
import com.prince.clearit.core.hash.ImageSignatureProviderImpl
import com.prince.clearit.data.apps.AppsRepositoryImpl
import com.prince.clearit.data.contacts.ContactsRepositoryImpl
import com.prince.clearit.data.email.EmailRepositoryImpl
import com.prince.clearit.data.media.FileEraserImpl
import com.prince.clearit.data.media.FileRepositoryImpl
import com.prince.clearit.data.media.StorageRepositoryImpl
import com.prince.clearit.data.media.TrashRepositoryImpl
import com.prince.clearit.domain.repository.AppsRepository
import com.prince.clearit.domain.repository.ContactsRepository
import com.prince.clearit.domain.repository.EmailRepository
import com.prince.clearit.domain.repository.FileEraser
import com.prince.clearit.domain.repository.FileHasher
import com.prince.clearit.domain.repository.FileRepository
import com.prince.clearit.domain.repository.ImageSignatureProvider
import com.prince.clearit.domain.repository.StorageRepository
import com.prince.clearit.domain.repository.TrashRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

@Qualifier @Retention(AnnotationRetention.BINARY) annotation class IoDispatcher

/** Adds Clearit's trash table. Must match TrashEntity exactly or Room refuses to open the database. */
private val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `trash_items` (`id` TEXT NOT NULL, `uri` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                "`size` INTEGER NOT NULL, `dateModifiedSec` INTEGER NOT NULL, `mime` TEXT, `kind` TEXT NOT NULL, " +
                "`source` TEXT NOT NULL, `relativePath` TEXT, `durationMs` INTEGER, `trashedAtMs` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))",
        )
    }
}

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @IoDispatcher fun ioDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides @Singleton
    fun database(@ApplicationContext context: Context): ClearitDatabase =
        Room.databaseBuilder(context, ClearitDatabase::class.java, "clearit.db")
            .addMigrations(MIGRATION_2_3)
            .apply { if (BuildConfig.DEBUG) fallbackToDestructiveMigration() }
            .build()

    @Provides fun hashCacheDao(db: ClearitDatabase): HashCacheDao = db.hashCacheDao()
    @Provides fun readerDao(db: ClearitDatabase): ReaderDao = db.readerDao()
    @Provides fun trashDao(db: ClearitDatabase): TrashDao = db.trashDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds @Singleton abstract fun storageRepository(impl: StorageRepositoryImpl): StorageRepository
    @Binds @Singleton abstract fun fileRepository(impl: FileRepositoryImpl): FileRepository
    @Binds @Singleton abstract fun trashRepository(impl: TrashRepositoryImpl): TrashRepository
    @Binds @Singleton abstract fun fileEraser(impl: FileEraserImpl): FileEraser
    @Binds @Singleton abstract fun contactsRepository(impl: ContactsRepositoryImpl): ContactsRepository
    @Binds @Singleton abstract fun appsRepository(impl: AppsRepositoryImpl): AppsRepository
    @Binds @Singleton abstract fun emailRepository(impl: EmailRepositoryImpl): EmailRepository
    @Binds @Singleton abstract fun fileHasher(impl: FileHasherImpl): FileHasher
    @Binds @Singleton abstract fun imageSignatures(impl: ImageSignatureProviderImpl): ImageSignatureProvider
}
