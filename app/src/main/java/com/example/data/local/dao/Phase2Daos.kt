package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.entity.BingoCardEntity
import com.example.data.local.entity.CalledNumberEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BingoCardDao {
    @Query("SELECT * FROM bingo_cards WHERE gameId = :gameId ORDER BY cardNumber ASC")
    fun observeCardsForGame(gameId: String): Flow<List<BingoCardEntity>>

    @Query("SELECT * FROM bingo_cards WHERE gameId = :gameId ORDER BY cardNumber ASC")
    suspend fun getCardsForGame(gameId: String): List<BingoCardEntity>

    @Query("SELECT * FROM bingo_cards WHERE gameId = :gameId AND playerId = :playerId ORDER BY cardNumber ASC")
    suspend fun getCardsForPlayer(gameId: String, playerId: String): List<BingoCardEntity>

    @Query("SELECT * FROM bingo_cards WHERE gameId = :gameId AND playerId = :playerId ORDER BY cardNumber ASC")
    fun observeCardsForPlayer(gameId: String, playerId: String): Flow<List<BingoCardEntity>>

    @Query("SELECT COUNT(*) FROM bingo_cards WHERE gameId = :gameId AND playerId = :playerId AND cardStatus != 'VOIDED'")
    suspend fun countActiveCardsForPlayer(gameId: String, playerId: String): Int

    @Query("SELECT COUNT(*) FROM bingo_cards WHERE gameId = :gameId AND cardStatus != 'VOIDED'")
    suspend fun countAssignedCardsForGame(gameId: String): Int

    @Query("SELECT COALESCE(MAX(cardNumber), 0) FROM bingo_cards WHERE gameId = :gameId")
    suspend fun getMaxCardNumber(gameId: String): Int

    @Query("SELECT EXISTS(SELECT 1 FROM bingo_cards WHERE gameId = :gameId AND cardNumber = :cardNumber)")
    suspend fun existsCardNumber(gameId: String, cardNumber: Int): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM bingo_cards WHERE gameId = :gameId AND cardFingerprint = :fingerprint)")
    suspend fun existsFingerprint(gameId: String, fingerprint: String): Boolean

    @Query("UPDATE bingo_cards SET cardStatus = :status WHERE cardId = :cardId")
    suspend fun updateCardStatus(cardId: String, status: String)

    @Query("SELECT * FROM bingo_cards ORDER BY gameId ASC, cardNumber ASC")
    suspend fun getAllCards(): List<BingoCardEntity>

    @Query("DELETE FROM bingo_cards")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(card: BingoCardEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(cards: List<BingoCardEntity>)
}

@Dao
interface CalledNumberDao {
    @Query("SELECT * FROM called_numbers WHERE gameId = :gameId ORDER BY callOrder ASC")
    fun observeCallsForGame(gameId: String): Flow<List<CalledNumberEntity>>

    @Query("SELECT * FROM called_numbers WHERE gameId = :gameId ORDER BY callOrder ASC")
    suspend fun getCallsForGame(gameId: String): List<CalledNumberEntity>

    @Query("SELECT * FROM called_numbers WHERE gameId = :gameId AND number = :number LIMIT 1")
    suspend fun findByNumber(gameId: String, number: Int): CalledNumberEntity?

    @Query("SELECT * FROM called_numbers WHERE gameId = :gameId AND idempotencyKey = :key LIMIT 1")
    suspend fun findByIdempotencyKey(gameId: String, key: String): CalledNumberEntity?

    @Query("SELECT COALESCE(MAX(callOrder), 0) FROM called_numbers WHERE gameId = :gameId")
    suspend fun getMaxCallOrder(gameId: String): Int

    @Query("SELECT * FROM called_numbers ORDER BY gameId ASC, callOrder ASC")
    suspend fun getAllCalls(): List<CalledNumberEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(calls: List<CalledNumberEntity>)

    @Query("DELETE FROM called_numbers")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(call: CalledNumberEntity)
}
