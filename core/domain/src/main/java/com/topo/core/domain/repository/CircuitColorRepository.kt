package com.topo.core.domain.repository

import com.topo.core.domain.model.CircuitColor
import kotlinx.coroutines.flow.Flow

/**
 * Circuit de couleurs de la salle : la liste ordonnee du plus facile au plus dur.
 *
 * Une seule liste pour toute l'application. Des circuits propres a chaque salle
 * supposeraient de transformer le champ texte « lieu » des seances en vraie
 * entite salle — un chantier a part, avec sa migration.
 */
interface CircuitColorRepository {

    /** Couleurs triees par difficulte croissante. */
    fun observeColors(): Flow<List<CircuitColor>>

    suspend fun getColors(): List<CircuitColor>

    /**
     * Range le circuit dans l'ordre de [colors], en UNE transaction. Les blocs
     * gardent leur couleur : seul le rang change.
     */
    suspend fun reorderColors(colors: List<CircuitColor>)

    /** @return la couleur creee, placee en fin de liste (la plus difficile). */
    suspend fun addColor(name: String, argb: Int): CircuitColor

    /**
     * Supprime une couleur.
     *
     * Les blocs qui la portaient perdent leur couleur mais SUBSISTENT
     * (ON DELETE SET NULL) : effacer une etiquette de circuit ne doit pas
     * effacer les ascensions qui l'utilisaient.
     */
    suspend fun deleteColor(colorId: String)
}
