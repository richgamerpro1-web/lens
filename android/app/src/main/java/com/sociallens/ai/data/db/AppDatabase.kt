package com.sociallens.ai.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import com.sociallens.ai.data.api.MatchType
import com.sociallens.ai.data.api.Platform
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "searches")
data class SearchEntity(
    @PrimaryKey val searchId: String,
    /** Search ids only mean something on the server that created them. */
    val serverUrl: String,
    val createdAt: Long,
    /** Small local preview; null for a search without an image. */
    val previewFile: String?,
    /** The keywords or post link, if any. */
    val queryText: String?,
    val exactCount: Int,
    val similarCount: Int,
    val topicCount: Int,
    /** Deleted by the user, but the server has not confirmed yet. Hidden, and retried later. */
    val deletePending: Boolean = false,
) {
    val totalCount get() = exactCount + similarCount + topicCount
}

@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val imageId: String,
    val platform: Platform,
    val sourceUrl: String,
    val author: String?,
    val postedAt: String?,
    val caption: String?,
    val thumbnailUrl: String,
    val matchType: MatchType,
    val score: Double?,
    val savedAt: Long,
)

@Dao
interface SearchDao {
    @Query(
        "SELECT * FROM searches WHERE serverUrl = :serverUrl AND NOT deletePending " +
            "ORDER BY createdAt DESC LIMIT :limit",
    )
    fun observe(serverUrl: String, limit: Int): Flow<List<SearchEntity>>

    @Query("SELECT * FROM searches WHERE serverUrl = :serverUrl AND deletePending")
    suspend fun pendingDeletes(serverUrl: String): List<SearchEntity>

    @Query("SELECT previewFile FROM searches WHERE NOT deletePending AND previewFile IS NOT NULL")
    suspend fun previewFiles(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(search: SearchEntity)

    @Query("UPDATE searches SET deletePending = 1, previewFile = NULL, queryText = NULL WHERE searchId = :id")
    suspend fun markDeleted(id: String)

    @Query(
        "UPDATE searches SET deletePending = 1, previewFile = NULL, queryText = NULL " +
            "WHERE serverUrl = :serverUrl",
    )
    suspend fun markAllDeleted(serverUrl: String)

    @Query("DELETE FROM searches WHERE searchId = :id")
    suspend fun remove(id: String)
}

@Dao
interface FavoriteDao {
    @Query("SELECT * FROM favorites ORDER BY savedAt DESC")
    fun observe(): Flow<List<FavoriteEntity>>

    @Query("SELECT imageId FROM favorites")
    fun observeIds(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(favorite: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE imageId = :imageId")
    suspend fun remove(imageId: String): Int
}

@Database(entities = [SearchEntity::class, FavoriteEntity::class], version = 1)
abstract class AppDatabase : RoomDatabase() {
    abstract fun searches(): SearchDao
    abstract fun favorites(): FavoriteDao
}
