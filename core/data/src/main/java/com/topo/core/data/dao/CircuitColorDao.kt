package com.topo.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.topo.core.data.database.entity.CircuitColorEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CircuitColorDao {

    @Query("SELECT * FROM circuit_colors ORDER BY rank ASC")
    fun observeColors(): Flow<List<CircuitColorEntity>>

    @Query("SELECT * FROM circuit_colors ORDER BY rank ASC")
    suspend fun getColors(): List<CircuitColorEntity>

    @Query("SELECT COALESCE(MAX(rank), -1) + 1 FROM circuit_colors")
    suspend fun nextRank(): Int

    @Insert
    suspend fun insert(color: CircuitColorEntity)

    @Update
    suspend fun updateAll(colors: List<CircuitColorEntity>)

    @Query("DELETE FROM circuit_colors WHERE id = :colorId")
    suspend fun deleteById(colorId: String)

    /** Libere tous les rangs positifs : -1, -2, -3... restent uniques entre eux. */
    @Query("UPDATE circuit_colors SET rank = -rank - 1")
    suspend fun parkRanks()

    /**
     * Renumerote le circuit de 0 a n dans l'ordre de [ids]. Une couleur absente de
     * la liste (ajoutee entre-temps) garde sa place a la fin.
     *
     * JAMAIS de DELETE ici, meme suivi d'une reinsertion dans la meme transaction :
     * la cle etrangere des blocs est en ON DELETE SET NULL, et l'action part a
     * l'instruction, pas au commit. Tous les blocs perdaient ainsi leur couleur.
     *
     * Les rangs passent d'abord en negatif : un index UNIQUE porte sur `rank`, donc
     * echanger deux rangs directement violerait la contrainte entre les deux.
     */
    @Transaction
    suspend fun reorder(ids: List<String>) {
        val positions = ids.withIndex().associate { (index, id) -> id to index }
        val ordered = getColors().sortedBy { positions[it.id] ?: Int.MAX_VALUE }
        parkRanks()
        updateAll(ordered.mapIndexed { index, color -> color.copy(rank = index) })
    }

    /** Supprime une couleur et referme le trou qu'elle laisse dans les rangs. */
    @Transaction
    suspend fun deleteAndRenumber(colorId: String) {
        deleteById(colorId)
        reorder(emptyList())
    }
}
