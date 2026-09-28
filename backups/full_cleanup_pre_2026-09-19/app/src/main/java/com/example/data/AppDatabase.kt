package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Database(entities = [ClickConfig::class, ClickTarget::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun configDao(): ConfigDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context, scope: CoroutineScope): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "autoclicker_database"
                )
                .addCallback(AppDatabaseCallback(scope))
                .build()
                .also { instance ->
                    INSTANCE = instance
                    // Warm up / initialize the database on a background dispatcher so the first
                    // read (and the onCreate default-seeding callback) never runs on the main
                    // thread. DAO reads are suspend/Flow, so Room performs the actual I/O here
                    // on its own executor. Schema and data are untouched.
                    scope.launch(Dispatchers.IO) {
                        instance.configDao().getActiveConfig()
                    }
                }
            }
        }
    }

    private class AppDatabaseCallback(
        private val scope: CoroutineScope
    ) : RoomDatabase.Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) {
            super.onCreate(db)
            INSTANCE?.let { database ->
                scope.launch(Dispatchers.IO) {
                    val dao = database.configDao()
                    // Add default configs
                    val defaultSingleId = dao.insertConfig(
                        ClickConfig(
                            name = "الوضع الفردي الافتراضي",
                            clickInterval = 50L,
                            clickDuration = 2L,
                            isMultiTarget = false,
                            loopCount = 0,
                            isActive = true
                        )
                    )

                    val defaultMultiId = dao.insertConfig(
                        ClickConfig(
                            name = "الوضع المتعدد الافتراضي",
                            clickInterval = 50L,
                            clickDuration = 2L,
                            isMultiTarget = true,
                            loopCount = 0,
                            isActive = false
                        )
                    )

                    // Add targets for default multi target mode
                    dao.insertTargets(
                        listOf(
                            ClickTarget(configId = defaultMultiId.toInt(), x = 300, y = 600, clickDelay = 50L, orderIndex = 1),
                            ClickTarget(configId = defaultMultiId.toInt(), x = 500, y = 800, clickDelay = 50L, orderIndex = 2)
                        )
                    )
                }
            }
        }
    }
}
