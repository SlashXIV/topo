package com.topo.core.domain.repository

import com.topo.core.domain.model.Bloc
import com.topo.core.domain.model.BlocDetail
import com.topo.core.domain.model.BlocLevel
import com.topo.core.domain.model.BlocStatus
import com.topo.core.domain.model.Hold
import kotlinx.coroutines.flow.Flow

/** Acces aux blocs et a leur annotation complete. */
interface BlocRepository {

    fun observeBlocsForSession(sessionId: String): Flow<List<Bloc>>

    /** Prises des blocs d'une seance, par identifiant de bloc, pour les vignettes. */
    fun observeHoldsForSession(sessionId: String): Flow<Map<String, List<Hold>>>

    /**
     * Tous les blocs, toutes seances confondues.
     *
     * Les statistiques portent sur l'historique entier : les agreger seance par
     * seance obligerait a collecter autant de flux que de seances, et a les
     * recombiner a chaque emission.
     */
    fun observeAllBlocs(): Flow<List<Bloc>>

    /**
     * Le bloc avec ses prises et ses mouvements, en un seul flux.
     *
     * Emettre les trois ensembles ensemble evite un etat intermediaire incoherent
     * a l'ecran (des mouvements pointant vers des prises pas encore chargees).
     * Emet `null` si le bloc a ete supprime.
     */
    fun observeBlocDetail(blocId: String): Flow<BlocDetail?>

    /**
     * Enregistre un bloc a partir d'une image DEJA copiee dans le stockage interne.
     *
     * Le repository ne prend pas en charge la copie : c'est le role de
     * [BlocImageStore], qui garantit l'atomicite du fichier avant que la base n'en
     * connaisse le chemin. Une ligne referencant un fichier inexistant serait
     * irreparable.
     *
     * @return l'identifiant du bloc cree.
     */
    suspend fun createBloc(
        sessionId: String,
        imagePath: String,
        imageWidth: Int,
        imageHeight: Int,
        grade: String? = null,
    ): String

    /**
     * Compte un bloc reussi sans photo, identifie par sa seule difficulte : une
     * couleur du circuit, ou une cotation dans son echelle.
     *
     * @param status [BlocStatus.FLASHED] ou [BlocStatus.SENT].
     * @param sentAt date de la seance, pas de la saisie : completer une seance d'il y a
     *        deux mois ne doit pas gonfler le mois en cours.
     */
    suspend fun logWithoutPhoto(sessionId: String, level: BlocLevel, status: BlocStatus, sentAt: Long)

    /** Retire le dernier bloc sans photo de cette difficulte et de ce statut, s'il y en a un. */
    suspend fun unlogWithoutPhoto(sessionId: String, level: BlocLevel, status: BlocStatus)

    /**
     * Lecture ponctuelle d'un bloc.
     *
     * Distincte des flux d'observation : les cas d'usage qui modifient un bloc ont
     * besoin de son etat courant une fois, pas d'un abonnement. Collecter un Flow
     * pour en prendre le premier element ouvrirait puis fermerait un abonnement a
     * chaque appui sur un bouton.
     */
    suspend fun getBloc(blocId: String): Bloc?

    suspend fun updateBloc(bloc: Bloc)

    /** Supprime le bloc, son annotation (cascade SQLite) et son fichier image. */
    suspend fun deleteBloc(blocId: String)
}
