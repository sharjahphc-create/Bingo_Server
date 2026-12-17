package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.entity.GamePatternEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.data.local.entity.WinningPatternEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface WinningPatternDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(pattern: WinningPatternEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(patterns: List<WinningPatternEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(pattern: WinningPatternEntity)

    @Query("SELECT * FROM winning_patterns WHERE bingoFormat = :bingoFormat ORDER BY isPreset DESC, createdAt ASC, name ASC")
    fun observePatternsByFormat(bingoFormat: String): Flow<List<WinningPatternEntity>>

    @Query("SELECT * FROM winning_patterns WHERE bingoFormat = :bingoFormat ORDER BY isPreset DESC, createdAt ASC, name ASC")
    suspend fun getPatternsByFormat(bingoFormat: String): List<WinningPatternEntity>

    @Query("SELECT * FROM winning_patterns WHERE patternId = :patternId LIMIT 1")
    suspend fun getById(patternId: String): WinningPatternEntity?

    @Query("SELECT * FROM winning_patterns WHERE patternId IN (:patternIds)")
    suspend fun getByIds(patternIds: List<String>): List<WinningPatternEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM winning_patterns WHERE bingoFormat = :bingoFormat AND LOWER(name) = LOWER(:name))")
    suspend fun existsNameForFormat(bingoFormat: String, name: String): Boolean

    @Query("SELECT * FROM winning_patterns ORDER BY isPreset DESC, createdAt ASC, patternId ASC")
    suspend fun getAllPatterns(): List<WinningPatternEntity>

    @Query("DELETE FROM winning_patterns WHERE isPreset = 0")
    suspend fun deleteAllCustomPatterns()

    @Query("DELETE FROM winning_patterns WHERE patternId = :patternId AND isPreset = 0")
    suspend fun deleteCustomPattern(patternId: String): Int
}

@Dao
interface GamePatternDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(links: List<GamePatternEntity>)

    @Query("DELETE FROM game_patterns WHERE gameId = :gameId")
    suspend fun clearForGame(gameId: String)

    @Query(
        """
        SELECT wp.* FROM winning_patterns wp
        INNER JOIN game_patterns gp ON wp.patternId = gp.patternId
        WHERE gp.gameId = :gameId
        ORDER BY gp.sortOrder ASC, wp.name ASC
        """
    )
    fun observePatternsForGame(gameId: String): Flow<List<WinningPatternEntity>>

    @Query("SELECT * FROM game_patterns ORDER BY gameId ASC, sortOrder ASC")
    suspend fun getAllLinks(): List<GamePatternEntity>

    @Query("DELETE FROM game_patterns")
    suspend fun deleteAll()

    @Query(
        """
        SELECT wp.* FROM winning_patterns wp
        INNER JOIN game_patterns gp ON wp.patternId = gp.patternId
        WHERE gp.gameId = :gameId
        ORDER BY gp.sortOrder ASC, wp.name ASC
        """
    )
    suspend fun getPatternsForGame(gameId: String): List<WinningPatternEntity>
}

@Dao
interface WinnerRecordDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(records: List<WinnerRecordEntity>)

    @Query("SELECT * FROM winner_records WHERE gameId = :gameId ORDER BY detectedAt DESC, cardNumber ASC")
    fun observeWinnersForGame(gameId: String): Flow<List<WinnerRecordEntity>>

    @Query("SELECT * FROM winner_records WHERE gameId = :gameId ORDER BY detectedAt ASC, cardNumber ASC")
    suspend fun getWinnersForGame(gameId: String): List<WinnerRecordEntity>

    @Query("SELECT * FROM winner_records WHERE winnerId = :winnerId LIMIT 1")
    suspend fun getById(winnerId: String): WinnerRecordEntity?

    @Query(
        """
        UPDATE winner_records
        SET status = :status, reviewedAt = :reviewedAt, overrideReason = :overrideReason
        WHERE winnerId = :winnerId
        """
    )
    suspend fun updateReviewStatus(
        winnerId: String,
        status: String,
        reviewedAt: Long,
        overrideReason: String?
    )

    @Query("SELECT * FROM winner_records ORDER BY detectedAt DESC")
    fun observeAllWinners(): Flow<List<WinnerRecordEntity>>

    @Query("SELECT * FROM winner_records ORDER BY detectedAt ASC, winnerId ASC")
    suspend fun getAllWinners(): List<WinnerRecordEntity>

    @Query("DELETE FROM winner_records")
    suspend fun deleteAll()

    @Query(
        """
        SELECT COUNT(*) FROM winner_records
        WHERE gameId = :gameId AND cardId = :cardId AND status IN ('DETECTED', 'CONFIRMED', 'DISPUTED')
        """
    )
    suspend fun countActiveWinsForCard(gameId: String, cardId: String): Int
}
