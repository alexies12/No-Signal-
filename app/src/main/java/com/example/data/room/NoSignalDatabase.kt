package com.example.data.room

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        LocalIdentityEntity::class,
        FamilyGroupEntity::class,
        PendingFamilyInviteEntity::class,
        FamilyChatMessageEntity::class,
        EmergencyInfoEntity::class,
        OfflineMessageEntity::class,
        RelayPacketEntity::class,
        TrustEndorsementEntity::class,
        RecoveryBackupEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class NoSignalDatabase : RoomDatabase() {

    abstract fun noSignalDao(): NoSignalDao

    companion object {
        @Volatile
        private var INSTANCE: NoSignalDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS family_chat_messages (
                        id TEXT NOT NULL PRIMARY KEY,
                        senderName TEXT NOT NULL,
                        messageText TEXT NOT NULL,
                        timestamp INTEGER NOT NULL,
                        isFromMe INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE family_chat_messages ADD COLUMN deliveryStatus TEXT NOT NULL DEFAULT 'SAVED_LOCAL'"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS pending_family_invites (
                        id TEXT NOT NULL PRIMARY KEY,
                        familyId TEXT NOT NULL,
                        familyName TEXT NOT NULL,
                        inviteCode TEXT NOT NULL,
                        senderName TEXT NOT NULL,
                        senderIdentityId TEXT NOT NULL,
                        senderDeviceAddress TEXT NOT NULL,
                        timestamp INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS relay_packets (
                        packetId TEXT NOT NULL PRIMARY KEY,
                        destinationHash TEXT NOT NULL,
                        payload TEXT NOT NULL,
                        ttlHops INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE local_identity ADD COLUMN privateKeyEncrypted TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE family_group ADD COLUMN groupKeyEncrypted TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE pending_family_invites ADD COLUMN senderPublicKeyHex TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE pending_family_invites ADD COLUMN groupKeyEncrypted TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE pending_family_invites ADD COLUMN announcement TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE pending_family_invites ADD COLUMN membersJson TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE family_chat_messages ADD COLUMN senderId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE family_chat_messages ADD COLUMN isEncrypted INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE offline_messages ADD COLUMN senderId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE offline_messages ADD COLUMN senderName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE offline_messages ADD COLUMN recipientId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE offline_messages ADD COLUMN isIncoming INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE trust_endorsements ADD COLUMN peerPublicKeyHex TEXT NOT NULL DEFAULT ''")
            }
        }

        fun getDatabase(context: Context): NoSignalDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    NoSignalDatabase::class.java,
                    "nosignal_offline_db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
