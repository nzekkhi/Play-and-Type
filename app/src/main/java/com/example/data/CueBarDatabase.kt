package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [TrackEntity::class, BookmarkEntity::class],
    version = 1,
    exportSchema = false
)
abstract class CueBarDatabase : RoomDatabase() {
    abstract fun cueBarDao(): CueBarDao

    companion object {
        @Volatile
        private var INSTANCE: CueBarDatabase? = null

        fun getInstance(context: Context): CueBarDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    CueBarDatabase::class.java,
                    "cuebar_database"
                ).fallbackToDestructiveMigration(dropAllTables = true).build().also { INSTANCE = it }
            }
        }
    }
}
