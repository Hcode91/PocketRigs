package app.gamenative.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import app.gamenative.data.StoreGame
import app.gamenative.data.isFromKnownStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface StoreGameDao {
    // Rows of a store this build does not have stay in the table, for a build that does, but are
    // never handed out: everything that reads a game looks its store up by name.
    @Query("SELECT * FROM store_games ORDER BY title COLLATE NOCASE ASC")
    fun observeEveryRow(): Flow<List<StoreGame>>

    fun observeAll(): Flow<List<StoreGame>> = observeEveryRow().map { games -> games.filter { it.isFromKnownStore() } }

    @Query("SELECT * FROM store_games")
    suspend fun getEveryRow(): List<StoreGame>

    suspend fun getAll(): List<StoreGame> = getEveryRow().filter { it.isFromKnownStore() }

    @Query("SELECT * FROM store_games WHERE app_id = :appId")
    suspend fun getRow(appId: Int): StoreGame?

    suspend fun getByAppId(appId: Int): StoreGame? = getRow(appId)?.takeIf { it.isFromKnownStore() }

    @Query("SELECT * FROM store_games WHERE source = :source")
    suspend fun getBySource(source: String): List<StoreGame>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(games: List<StoreGame>)

    @Update
    suspend fun update(game: StoreGame)

    @Delete
    suspend fun delete(games: List<StoreGame>)

    /**
     * Replaces [source]'s library with [owned], keeping each known game's id, install state and
     * play history. Games no longer owned are dropped unless they are installed.
     */
    @Transaction
    suspend fun replaceLibrary(source: String, owned: List<StoreGame>) {
        val existing = getBySource(source).associateBy { it.productId }
        insertAll(
            owned.map { game ->
                existing[game.productId]?.let { old ->
                    game.copy(
                        appId = old.appId,
                        isInstalled = old.isInstalled,
                        installPath = old.installPath,
                        installSize = old.installSize,
                        installedVersion = old.installedVersion,
                        latestVersion = game.latestVersion.ifEmpty { old.latestVersion },
                        unsupportedReason = game.unsupportedReason.ifEmpty { old.unsupportedReason },
                        lastPlayed = old.lastPlayed,
                    )
                } ?: game
            },
        )
        val ownedIds = owned.mapTo(HashSet()) { it.productId }
        delete(existing.values.filter { it.productId !in ownedIds && !it.isInstalled })
    }

    @Query("UPDATE store_games SET unsupported_reason = '' WHERE source = :source AND unsupported_reason IN (:reasons)")
    suspend fun clearUnsupportedReasons(source: String, reasons: List<String>)

    @Query("DELETE FROM store_games WHERE source = :source AND is_installed = 0")
    suspend fun deleteNotInstalled(source: String)
}
