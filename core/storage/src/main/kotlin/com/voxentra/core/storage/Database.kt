package com.voxentra.core.storage

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import javax.inject.Singleton

/**
 * Optional local history of Voxentra *sessions* (not an M-PESA ledger). Only masked data:
 * recipient is stored as label + last 3 digits; no transcript, no full number.
 */
@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMillis: Long,
    val paymentType: String,
    val providerId: String,
    val mode: String,
    val maskedRecipient: String,
    val amountMinor: Long?,
    /** HANDOFF_STARTED, CANCELLED, UNKNOWN_RESULT, SIMULATED_APPROVED, SIMULATED_DECLINED, ERROR */
    val outcome: String,
)

/** User-saved payment template; sensitive identifiers are Keystore-encrypted. */
@Entity(tableName = "templates")
data class TemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val paymentType: String,
    val encryptedTarget: String,
    val encryptedAccount: String?,
    val maskedTarget: String,
    val createdAtMillis: Long,
)

/** Persisted capability verification record (docs/PROVIDER_CAPABILITIES.md mirror). */
@Entity(tableName = "capability_records", primaryKeys = ["providerId", "level"])
data class CapabilityRecordEntity(
    val providerId: String,
    val level: String,
    val evidence: String,
    val verifiedOn: String,
    val deviceModel: String,
    val interfaceVersion: String?,
)

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY timestampMillis DESC LIMIT 200")
    fun observe(): Flow<List<HistoryEntity>>

    @Insert suspend fun insert(e: HistoryEntity): Long

    @Query("DELETE FROM history") suspend fun clear()

    @Query("DELETE FROM history WHERE timestampMillis < :before") suspend fun deleteOlderThan(before: Long)
}

@Dao
interface TemplateDao {
    @Query("SELECT * FROM templates ORDER BY name") fun observe(): Flow<List<TemplateEntity>>

    @Query("SELECT * FROM templates WHERE id = :id") suspend fun get(id: Long): TemplateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(e: TemplateEntity): Long

    @Query("DELETE FROM templates WHERE id = :id") suspend fun delete(id: Long)

    @Query("DELETE FROM templates") suspend fun clear()
}

@Dao
interface CapabilityDao {
    @Query("SELECT * FROM capability_records") fun observe(): Flow<List<CapabilityRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(e: CapabilityRecordEntity)

    @Query("DELETE FROM capability_records") suspend fun clear()
}

@Database(
    entities = [HistoryEntity::class, TemplateEntity::class, CapabilityRecordEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class VoxentraDatabase : RoomDatabase() {
    abstract fun history(): HistoryDao
    abstract fun templates(): TemplateDao
    abstract fun capabilities(): CapabilityDao
}

@Module
@InstallIn(SingletonComponent::class)
object StorageModule {
    @Provides @Singleton
    fun db(@ApplicationContext context: Context): VoxentraDatabase =
        Room.databaseBuilder(context, VoxentraDatabase::class.java, "voxentra.db").build()

    @Provides fun history(db: VoxentraDatabase) = db.history()
    @Provides fun templates(db: VoxentraDatabase) = db.templates()
    @Provides fun capabilities(db: VoxentraDatabase) = db.capabilities()

    @Provides @Singleton
    fun fieldCipher(impl: KeystoreCipher): FieldCipher = impl
}
