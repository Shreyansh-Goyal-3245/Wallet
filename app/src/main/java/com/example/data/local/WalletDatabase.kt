package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

object WalletMigrations {
  // Explicit non-destructive migration registry. v1 is the initial release schema.
  // Future versions MUST append verified Migration(oldVersion, newVersion) entries here.
  val ALL_MIGRATIONS: Array<Migration> = emptyArray()
}

@Database(
  entities = [DeviceEntity::class, ActivityEventEntity::class],
  version = 1,
  exportSchema = true,
)
abstract class WalletDatabase : RoomDatabase() {
  abstract fun walletDao(): WalletDao

  companion object {
    const val DATABASE_NAME = "wallet_offline.db"

    fun build(context: Context): WalletDatabase =
      Room.databaseBuilder(
          context.applicationContext,
          WalletDatabase::class.java,
          DATABASE_NAME,
        )
        // Strictly NO fallbackToDestructiveMigration() — preserve user data on future upgrades.
        .addMigrations(*WalletMigrations.ALL_MIGRATIONS)
        .build()
  }
}
