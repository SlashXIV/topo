package com.topo.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.topo.core.data.database.entity.BlocEntity
import com.topo.core.data.database.entity.CircuitColorEntity
import com.topo.core.data.database.entity.HoldEntity
import com.topo.core.data.database.entity.MovementEntity
import com.topo.core.data.database.entity.SessionEntity
import com.topo.core.data.database.entity.SettingsEntity

/** Le contenu de toutes les tables. Une table ajoutee au schema s'ajoute ici : un test le verifie. */
data class LogbookSnapshot(
    val sessions: List<SessionEntity>,
    val colors: List<CircuitColorEntity>,
    val blocs: List<BlocEntity>,
    val holds: List<HoldEntity>,
    val movements: List<MovementEntity>,
    val settings: List<SettingsEntity>,
)

/**
 * Lecture et remplacement du carnet entier, pour la sauvegarde.
 *
 * Les lignes passent par les entites plutot que par une copie du fichier SQLite : la
 * base ouverte n'a pas a etre fermee ni remplacee sous les ecrans abonnes, et Room
 * leur reemet le nouveau contenu.
 */
@Dao
interface BackupDao {

    /** Dans une transaction : une ecriture entre deux tables donnerait un carnet incoherent. */
    @Transaction
    suspend fun snapshot() = LogbookSnapshot(sessions(), colors(), blocs(), holds(), movements(), settings())

    /** Parents d'abord : les cles etrangeres sont verifiees a chaque ligne. */
    @Transaction
    suspend fun replaceWith(snapshot: LogbookSnapshot) {
        // Emporte blocs, prises et mouvements par cascade.
        deleteSessions()
        deleteColors()
        deleteSettings()
        insertSessions(snapshot.sessions)
        insertColors(snapshot.colors)
        insertBlocs(snapshot.blocs)
        insertHolds(snapshot.holds)
        insertMovements(snapshot.movements)
        insertSettings(snapshot.settings)
    }

    @Query("SELECT * FROM sessions") suspend fun sessions(): List<SessionEntity>
    @Query("SELECT * FROM circuit_colors") suspend fun colors(): List<CircuitColorEntity>
    @Query("SELECT * FROM blocs") suspend fun blocs(): List<BlocEntity>
    @Query("SELECT * FROM holds") suspend fun holds(): List<HoldEntity>
    @Query("SELECT * FROM movements") suspend fun movements(): List<MovementEntity>
    @Query("SELECT * FROM settings") suspend fun settings(): List<SettingsEntity>

    @Query("DELETE FROM sessions") suspend fun deleteSessions()
    @Query("DELETE FROM circuit_colors") suspend fun deleteColors()
    @Query("DELETE FROM settings") suspend fun deleteSettings()

    @Insert suspend fun insertSessions(rows: List<SessionEntity>)
    @Insert suspend fun insertColors(rows: List<CircuitColorEntity>)
    @Insert suspend fun insertBlocs(rows: List<BlocEntity>)
    @Insert suspend fun insertHolds(rows: List<HoldEntity>)
    @Insert suspend fun insertMovements(rows: List<MovementEntity>)
    @Insert suspend fun insertSettings(rows: List<SettingsEntity>)
}
