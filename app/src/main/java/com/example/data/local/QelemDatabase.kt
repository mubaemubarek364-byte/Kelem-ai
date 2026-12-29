package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [ChatSessionEntity::class, ChatMessageEntity::class, SavedPromptEntity::class],
    version = 1,
    exportSchema = false
)
abstract class QelemDatabase : RoomDatabase() {
    abstract fun qelemDao(): QelemDao

    companion object {
        @Volatile
        private var INSTANCE: QelemDatabase? = null

        fun getInstance(context: Context): QelemDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    QelemDatabase::class.java,
                    "qelem_assistant.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
