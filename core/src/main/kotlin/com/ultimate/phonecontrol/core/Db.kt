package com.ultimate.phonecontrol.core

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity data class BatterySample(@PrimaryKey val time: Long, val level: Int, val tempC: Float, val currentMa: Int, val charging: Boolean,
    @ColumnInfo(defaultValue = "") val profile: String = "", @ColumnInfo(defaultValue = "0") val chargeUah: Long = 0)
/** What one cleanup really deleted. */
@Entity data class CleanRow(@PrimaryKey(autoGenerate = true) val id: Long = 0, val time: Long, val source: String, val deleted: Int, val bytes: Long, val failed: Int, val json: String)
@Entity data class ReportRow(@PrimaryKey(autoGenerate = true) val id: Long = 0, val time: Long, val json: String)
@Entity data class CustomPreset(@PrimaryKey val id: String, val json: String)
@Entity data class GameEntry(@PrimaryKey val pkg: String, val presetId: String = "gaming_max", val overlay: Boolean = true, val hidden: Boolean = false,
    /** -1 means: whatever the preset or the user has set. */
    @ColumnInfo(defaultValue = "-1") val brightness: Int = -1, @ColumnInfo(defaultValue = "-1") val timeoutSec: Int = -1, @ColumnInfo(defaultValue = "-1") val dnd: Int = -1,
    @ColumnInfo(defaultValue = "0") val ping: Boolean = false)
@Entity data class GameSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pkg: String, val start: Long, val durationMs: Long, val batteryUsed: Int, val maxTempC: Float, val avgFps: Int,
    val low1Fps: Int = 0, val p99Ms: Float = 0f, val pingMs: Float = 0f, val maxRamPct: Int = 0,
)
@Entity data class Rule(
    @PrimaryKey val type: String, val enabled: Boolean, val threshold: Int, val presetId: String = "",
    val startMin: Int = 0, val endMin: Int = 0,
)
/** One verifiable change: what, why, old and new value, result and whether it was reverted. */
@Entity data class Tx(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val time: Long, val source: String, val knob: String,
    val oldValue: Int?, val newValue: Int, val status: String, val detail: String, val access: String, val reverted: Boolean = false,
)
@Entity data class Clip(@PrimaryKey(autoGenerate = true) val id: Long = 0, val text: String, val time: Long, val pinned: Boolean = false)

@Dao interface UpcDao {
    @Insert suspend fun add(t: Tx): Long
    @Query("SELECT * FROM Tx ORDER BY id DESC LIMIT 300") fun transactions(): Flow<List<Tx>>
    @Query("UPDATE Tx SET reverted = 1 WHERE id = :id") suspend fun markReverted(id: Long)
    @Query("DELETE FROM Tx WHERE id NOT IN (SELECT id FROM Tx ORDER BY id DESC LIMIT 1000)") suspend fun trimTx()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun add(s: BatterySample)
    @Query("SELECT * FROM BatterySample WHERE time > :since ORDER BY time") fun samples(since: Long): Flow<List<BatterySample>>
    @Query("DELETE FROM BatterySample WHERE time < :before") suspend fun trimSamples(before: Long)

    @Insert suspend fun add(r: CleanRow): Long
    @Query("SELECT * FROM CleanRow ORDER BY time DESC LIMIT 50") fun cleanups(): Flow<List<CleanRow>>
    @Query("DELETE FROM CleanRow") suspend fun clearCleanups()

    @Insert suspend fun add(r: ReportRow): Long
    @Query("SELECT * FROM ReportRow ORDER BY time DESC LIMIT 50") fun reports(): Flow<List<ReportRow>>
    @Query("DELETE FROM ReportRow") suspend fun clearReports()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(p: CustomPreset)
    @Query("SELECT * FROM CustomPreset") fun presets(): Flow<List<CustomPreset>>
    @Query("DELETE FROM CustomPreset WHERE id = :id") suspend fun deletePreset(id: String)
    @Query("DELETE FROM CustomPreset") suspend fun clearPresets()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(g: GameEntry)
    @Query("SELECT * FROM GameEntry") fun games(): Flow<List<GameEntry>>
    @Query("DELETE FROM GameEntry") suspend fun clearGames()
    @Insert suspend fun add(s: GameSession)
    @Query("SELECT * FROM GameSession ORDER BY start DESC LIMIT 200") fun sessions(): Flow<List<GameSession>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(r: Rule)
    @Query("SELECT * FROM Rule") fun rules(): Flow<List<Rule>>
    @Query("DELETE FROM Rule") suspend fun clearRules()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(c: Clip)
    @Query("SELECT * FROM Clip ORDER BY pinned DESC, time DESC") fun clips(): Flow<List<Clip>>
    @Query("DELETE FROM Clip WHERE id = :id") suspend fun deleteClip(id: Long)
}

@Database(
    entities = [BatterySample::class, ReportRow::class, CustomPreset::class, GameEntry::class, GameSession::class, Rule::class, Clip::class, Tx::class,
        CleanRow::class],
    version = 2, autoMigrations = [AutoMigration(1, 2)],
)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): UpcDao
    companion object { fun create(c: Context) = Room.databaseBuilder(c, AppDb::class.java, "upc.db").build() }
}
