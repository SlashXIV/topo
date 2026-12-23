package com.topo.core.data

import com.topo.core.data.mapper.toDomain
import com.topo.core.data.repository.BetaRepositoryImpl
import com.topo.core.data.repository.BlocRepositoryImpl
import com.topo.core.data.repository.CircuitColorRepositoryImpl
import com.topo.core.domain.model.BlocLevel
import com.topo.core.domain.model.BlocStatus
import com.topo.core.domain.model.BoundingBox
import com.topo.core.domain.model.GradeScale
import com.topo.core.domain.model.DetectedHold
import com.topo.core.domain.model.HoldColor
import com.topo.core.domain.model.HoldKind
import com.topo.core.domain.model.HoldOrigin
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import com.topo.core.data.database.TopoDatabase
import com.topo.core.data.database.applyTopoConfiguration
import com.topo.core.data.database.entity.BlocEntity
import com.topo.core.data.database.entity.HoldEntity
import com.topo.core.data.database.entity.MovementEntity
import com.topo.core.data.database.entity.CircuitColorEntity
import com.topo.core.data.database.entity.SessionEntity
import com.google.common.truth.Truth.assertThat
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Validation du schema et de la configuration de la base (Sprint 1).
 *
 * La base est ouverte SUR FICHIER, pas en memoire : le mode WAL n'existe pas pour
 * une base en memoire, et c'est precisement l'une des proprietes a verifier.
 *
 * La configuration testee est celle de la production : le test appelle la meme
 * `applyTopoConfiguration()` que le module Hilt.
 */
@RunWith(AndroidJUnit4::class)
class TopoDatabaseTest {

    private lateinit var database: TopoDatabase
    private val databaseName = "topo-test-${UUID.randomUUID()}.db"

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.databaseBuilder(context, TopoDatabase::class.java, databaseName)
            .applyTopoConfiguration()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
        ApplicationProvider.getApplicationContext<Context>().deleteDatabase(databaseName)
    }

    // --- Configuration -----------------------------------------------------

    @Test
    fun journal_mode_is_write_ahead_logging() {
        val mode = database.openHelper.readableDatabase
            .query("PRAGMA journal_mode")
            .use { cursor ->
                cursor.moveToFirst()
                cursor.getString(0)
            }

        // Sans WAL, une ecriture verrouille tout le fichier et gele les lectures :
        // c'est le gel de l'interface que toute l'architecture cherche a eviter.
        assertThat(mode.lowercase()).isEqualTo("wal")
    }

    @Test
    fun foreign_key_enforcement_is_active() {
        val enabled = database.openHelper.readableDatabase
            .query("PRAGMA foreign_keys")
            .use { cursor ->
                cursor.moveToFirst()
                cursor.getInt(0)
            }

        // Toute l'integrite du modele repose sur les cascades ON DELETE. Si la
        // contrainte n'etait pas appliquee, elles seraient silencieusement ignorees.
        assertThat(enabled).isEqualTo(1)
    }

    @Test
    fun orphan_bloc_is_rejected() = runTest {
        val orphan = bloc(sessionId = "session-inexistante")

        val error = runCatching { database.blocDao().insert(orphan) }.exceptionOrNull()

        assertThat(error).isNotNull()
    }

    // --- Cascades ----------------------------------------------------------

    @Test
    fun deleting_a_session_cascades_to_blocs_holds_and_movements() = runTest {
        val session = session()
        val bloc = bloc(sessionId = session.id)
        val start = hold(blocId = bloc.id)
        val target = hold(blocId = bloc.id)

        database.sessionDao().upsert(session)
        database.blocDao().insert(bloc)
        database.holdDao().insertAll(listOf(start, target))
        database.movementDao().insertAll(
            listOf(movement(blocId = bloc.id, order = 0, source = start.id, target = target.id)),
        )

        database.sessionDao().deleteById(session.id)

        assertThat(database.holdDao().getHolds(bloc.id)).isEmpty()
        assertThat(database.movementDao().getMovements(bloc.id)).isEmpty()
        assertThat(database.blocDao().getImagePath(bloc.id)).isNull()
    }

    /**
     * Cascade sur la prise CIBLE : un mouvement qui arrive sur une prise supprimee
     * n'a plus de sens, il disparait avec elle.
     */
    @Test
    fun deleting_a_target_hold_deletes_the_movement() = runTest {
        val session = session()
        val bloc = bloc(sessionId = session.id)
        val start = hold(blocId = bloc.id)
        val target = hold(blocId = bloc.id)
        val move = movement(blocId = bloc.id, order = 0, source = start.id, target = target.id)

        database.sessionDao().upsert(session)
        database.blocDao().insert(bloc)
        database.holdDao().insertAll(listOf(start, target))
        database.movementDao().insertAll(listOf(move))

        database.holdDao().deleteById(target.id)

        assertThat(database.movementDao().getMovements(bloc.id)).isEmpty()
    }

    /**
     * SET NULL sur la prise SOURCE : le mouvement reste valide, il devient un
     * mouvement de depart (la main vient du sol). Le supprimer perdrait de
     * l'information. C'est la dissymetrie volontaire du modele.
     */
    @Test
    fun deleting_a_source_hold_nulls_the_reference_without_deleting_the_movement() = runTest {
        val session = session()
        val bloc = bloc(sessionId = session.id)
        val start = hold(blocId = bloc.id)
        val target = hold(blocId = bloc.id)
        val move = movement(blocId = bloc.id, order = 0, source = start.id, target = target.id)

        database.sessionDao().upsert(session)
        database.blocDao().insert(bloc)
        database.holdDao().insertAll(listOf(start, target))
        database.movementDao().insertAll(listOf(move))

        database.holdDao().deleteById(start.id)

        val remaining = database.movementDao().getMovements(bloc.id)
        assertThat(remaining).hasSize(1)
        assertThat(remaining.single().sourceHoldId).isNull()
        assertThat(remaining.single().targetHoldId).isEqualTo(target.id)
    }

    // --- Circuit de couleurs -----------------------------------------------

    /**
     * Regression : le circuit etait reecrit par un DELETE puis un INSERT. La cle
     * etrangere en ON DELETE SET NULL se declenchait au passage, et TOUS les blocs
     * perdaient leur couleur des qu'on en deplacait une dans les reglages.
     */
    @Test
    fun reordering_the_circuit_keeps_the_colour_of_every_bloc() = runTest {
        val session = session()
        database.sessionDao().upsert(session)
        val repository = CircuitColorRepositoryImpl(database.circuitColorDao())
        val circuit = repository.getColors()
        val blocs = circuit.map { bloc(sessionId = session.id).copy(colorId = it.id) }
        blocs.forEach { database.blocDao().insert(it) }

        repository.reorderColors(circuit.reversed().mapIndexed { rank, color -> color.copy(rank = rank) })

        assertThat(repository.getColors().map { it.id }).isEqualTo(circuit.map { it.id }.reversed())
        assertThat(repository.getColors().map { it.rank }).isEqualTo(circuit.indices.toList())
        blocs.forEach { assertThat(database.blocDao().getBloc(it.id)!!.colorId).isEqualTo(it.colorId) }
    }

    @Test
    fun deleting_a_colour_only_clears_the_blocs_that_wore_it() = runTest {
        val session = session()
        database.sessionDao().upsert(session)
        val repository = CircuitColorRepositoryImpl(database.circuitColorDao())
        val (removed, kept) = repository.getColors()
        val removedBloc = bloc(sessionId = session.id).copy(colorId = removed.id)
        val keptBloc = bloc(sessionId = session.id).copy(colorId = kept.id)
        database.blocDao().insert(removedBloc)
        database.blocDao().insert(keptBloc)

        repository.deleteColor(removed.id)

        assertThat(database.blocDao().getBloc(removedBloc.id)!!.colorId).isNull()
        assertThat(database.blocDao().getBloc(keptBloc.id)!!.colorId).isEqualTo(kept.id)
        // Rangs contigus depuis 0 : la position affichee EST la difficulte.
        val ranks = repository.getColors().map { it.rank }
        assertThat(ranks).isEqualTo(ranks.indices.toList())
    }

    /** Seule la migration v2 -> v3 l'amorcait : une installation neuve n'avait aucune couleur. */
    @Test
    fun a_fresh_database_starts_with_a_circuit_and_its_settings() = runTest {
        assertThat(database.circuitColorDao().getColors().map { it.rank }).isEqualTo((0..6).toList())
        assertThat(database.settingsDao().getSettings()).isNotNull()
    }

    // --- Blocs sans photo --------------------------------------------------

    @Test
    fun blocs_without_a_photo_count_in_the_session_and_can_be_taken_back() = runTest {
        val session = session()
        database.sessionDao().upsert(session)
        val photographed = bloc(sessionId = session.id, completed = true).copy(colorId = "vert")
        database.blocDao().insert(photographed)
        val repository = BlocRepositoryImpl(database.blocDao(), database.holdDao(), NoImageStore)
        val green = BlocLevel.Color("vert")
        val five = BlocLevel.Grade("5", GradeScale.CLIMB_UP, "violet")

        repeat(2) { repository.logWithoutPhoto(session.id, green, BlocStatus.FLASHED, session.date) }
        repository.logWithoutPhoto(session.id, green, BlocStatus.SENT, session.date)
        repository.logWithoutPhoto(session.id, five, BlocStatus.FLASHED, session.date)
        repository.unlogWithoutPhoto(session.id, green, BlocStatus.FLASHED)
        // Rien a retirer a ce niveau et ce statut : sans effet, surtout pas sur un voisin.
        repository.unlogWithoutPhoto(session.id, five, BlocStatus.SENT)

        repository.observeBlocsForSession(session.id).test {
            val (withPhoto, without) = awaitItem().partition { it.imagePath != null }
            assertThat(withPhoto.map { it.id }).containsExactly(photographed.id)
            assertThat(without.map { Triple(it.colorId, it.grade, it.status) }).containsExactly(
                Triple("vert", null, BlocStatus.FLASHED),
                Triple("vert", null, BlocStatus.SENT),
                Triple("violet", "5", BlocStatus.FLASHED),
            )
            assertThat(without.all { it.sentAt == session.date }).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
        database.sessionDao().observeSessionsWithCounts().test {
            assertThat(awaitItem().single().completedCount).isEqualTo(4)
            cancelAndIgnoreRemainingEvents()
        }
        // Le niveau se retire par son chiffre, meme si sa couleur a quitte le circuit.
        database.circuitColorDao().deleteAndRenumber("violet")
        repository.unlogWithoutPhoto(session.id, five, BlocStatus.FLASHED)
        repository.observeBlocsForSession(session.id).test {
            assertThat(awaitItem().filter { it.grade == "5" }).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
        // Un chemin vide designerait le repertoire des photos a l'effacement.
        assertThat(database.sessionDao().getImagePathsForSession(session.id)).containsExactly(photographed.imagePath)
    }

    // --- Contraintes d'integrite -------------------------------------------

    @Test
    fun two_movements_cannot_share_the_same_sequence_order() = runTest {
        val session = session()
        val bloc = bloc(sessionId = session.id)
        val target = hold(blocId = bloc.id)

        database.sessionDao().upsert(session)
        database.blocDao().insert(bloc)
        database.holdDao().insertAll(listOf(target))
        database.movementDao().insertAll(
            listOf(movement(blocId = bloc.id, order = 0, source = null, target = target.id)),
        )

        val error = runCatching {
            database.movementDao().insertAll(
                listOf(movement(blocId = bloc.id, order = 0, source = null, target = target.id)),
            )
        }.exceptionOrNull()

        assertThat(error).isNotNull()
    }

    // --- Reactivite et volume ----------------------------------------------

    /**
     * Une detection enregistree garde sa nature et sa couleur.
     *
     * Regression : le passage DetectedHold -> Hold omettait ces deux champs, et
     * leurs valeurs par defaut ont masque l'oubli a la compilation. Chaque prise
     * detectee arrivait en base comme une prise sans couleur, et le filtre par
     * couleur repondait « pas de couleur mesuree » sur toutes. Le test passe par
     * le vrai depot et la vraie base : c'est l'aller-retour qui etait casse.
     */
    @Test
    fun a_saved_detection_keeps_its_kind_and_colour() = runTest {
        val session = session()
        val bloc = bloc(sessionId = session.id)
        database.sessionDao().upsert(session)
        database.blocDao().insert(bloc)
        val repository = BetaRepositoryImpl(database.holdDao(), database.movementDao())
        val volume = DetectedHold(
            box = BoundingBox(0.4f, 0.5f, 0.2f, 0.3f),
            confidence = 0.8f,
            origin = HoldOrigin.MODEL,
            kind = HoldKind.VOLUME,
            color = HoldColor(45f, 0.1f, 4f),
        )

        repository.addHolds(bloc.id, listOf(volume))

        val saved = database.holdDao().getHolds(bloc.id).single().toDomain()
        assertThat(saved.kind).isEqualTo(HoldKind.VOLUME)
        assertThat(saved.color).isEqualTo(HoldColor(45f, 0.1f, 4f))
    }

    /**
     * Le cadre du bloc fait l'aller-retour par la vraie base, et les prises d'une
     * seance reviennent groupees par bloc. Meme lecon que pour la couleur : c'est
     * l'aller-retour qui se casse en silence quand un champ a une valeur par defaut.
     */
    @Test
    fun a_bloc_zone_and_its_session_holds_round_trip_through_the_database() = runTest {
        val session = session()
        val bloc = bloc(sessionId = session.id)
        database.sessionDao().upsert(session)
        database.blocDao().insert(bloc)
        val zone = BoundingBox(0.4f, 0.5f, 0.3f, 0.6f)
        val repository = BlocRepositoryImpl(database.blocDao(), database.holdDao(), NoImageStore)

        repository.updateBloc(repository.getBloc(bloc.id)!!.copy(detectionZone = zone))
        database.holdDao().insertAll(listOf(hold(blocId = bloc.id), hold(blocId = bloc.id)))

        assertThat(repository.getBloc(bloc.id)!!.detectionZone).isEqualTo(zone)
        repository.observeHoldsForSession(session.id).test {
            assertThat(awaitItem()[bloc.id]).hasSize(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun hold_flow_emits_on_insert() = runTest {
        val session = session()
        val bloc = bloc(sessionId = session.id)
        database.sessionDao().upsert(session)
        database.blocDao().insert(bloc)

        database.holdDao().observeHolds(bloc.id).test {
            assertThat(awaitItem()).isEmpty()

            database.holdDao().insertAll(listOf(hold(blocId = bloc.id)))

            // La base est la source de verite : aucune notification manuelle n'est
            // emise, c'est l'ecriture elle-meme qui declenche la reemission.
            assertThat(awaitItem()).hasSize(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun inserting_several_hundred_holds_stays_transactional() = runTest {
        val session = session()
        val bloc = bloc(sessionId = session.id)
        database.sessionDao().upsert(session)
        database.blocDao().insert(bloc)

        // Un mur de bloc depasse rarement 150 prises ; 500 valide une marge large.
        val holds = List(500) { hold(blocId = bloc.id) }
        database.holdDao().replaceForBloc(bloc.id, holds)

        assertThat(database.holdDao().getHolds(bloc.id)).hasSize(500)

        // Le remplacement est integral : l'ancien jeu ne survit pas.
        database.holdDao().replaceForBloc(bloc.id, List(3) { hold(blocId = bloc.id) })
        assertThat(database.holdDao().getHolds(bloc.id)).hasSize(3)
    }

    @Test
    fun session_summary_counts_blocs_and_completions() = runTest {
        val session = session()
        database.sessionDao().upsert(session)
        database.blocDao().insert(bloc(sessionId = session.id, completed = true))
        database.blocDao().insert(bloc(sessionId = session.id, completed = false))
        database.blocDao().insert(bloc(sessionId = session.id, completed = true))

        database.sessionDao().observeSessionsWithCounts().test {
            val row = awaitItem().single()
            assertThat(row.blocCount).isEqualTo(3)
            assertThat(row.completedCount).isEqualTo(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** La reglette : une couleur par bloc reussi, vide sans couleur, rien pour un echec. */
    @Test
    fun session_list_carries_the_colour_of_each_sent_bloc() = runTest {
        val session = session()
        database.sessionDao().upsert(session)
        val violet = CircuitColorEntity(id = "violet-test", name = "Violet", argb = 0xFF8E6C99.toInt(), rank = 99)
        database.circuitColorDao().insert(violet)
        database.blocDao().insert(bloc(sessionId = session.id, completed = true).copy(colorId = violet.id))
        database.blocDao().insert(bloc(sessionId = session.id, completed = true))
        database.blocDao().insert(bloc(sessionId = session.id, completed = false).copy(colorId = violet.id))

        database.sessionDao().observeSessionsWithCounts().test {
            val row = awaitItem().single()
            assertThat(row.toDomain().sentColors).containsExactly(violet.argb, null)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Une seance sans bloc doit apparaitre avec 0, d'ou le LEFT JOIN. */
    @Test
    fun session_without_bloc_is_listed_with_zero_counts() = runTest {
        database.sessionDao().upsert(session())

        database.sessionDao().observeSessionsWithCounts().test {
            val row = awaitItem().single()
            assertThat(row.blocCount).isEqualTo(0)
            assertThat(row.completedCount).isEqualTo(0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // --- Fabriques ---------------------------------------------------------

    private fun session() = SessionEntity(
        id = UUID.randomUUID().toString(),
        date = System.currentTimeMillis(),
        locationName = "Salle de test",
        notes = null,
    )

    private fun bloc(sessionId: String, completed: Boolean = false) = BlocEntity(
        id = UUID.randomUUID().toString(),
        sessionId = sessionId,
        imagePath = "${UUID.randomUUID()}.jpg",
        imageWidth = 3000,
        imageHeight = 4000,
        grade = "7A",
        gradeScale = null,
        colorId = null,
        // 3 = BlocStatus.SENT, 0 = PROJECT.
        status = if (completed) 3 else 0,
        attempts = 0,
        sentAt = null,
        feeling = null,
        createdAt = System.currentTimeMillis(),
    )

    private fun hold(blocId: String) = HoldEntity(
        id = UUID.randomUUID().toString(),
        blocId = blocId,
        bboxXCenter = 0.5f,
        bboxYCenter = 0.5f,
        bboxWidth = 0.08f,
        bboxHeight = 0.08f,
        confidenceScore = 1f,
        origin = 0,
    )

    private fun movement(blocId: String, order: Int, source: String?, target: String) =
        MovementEntity(
            id = UUID.randomUUID().toString(),
            blocId = blocId,
            sequenceOrder = order,
            limbType = 1,
            sourceHoldId = source,
            targetHoldId = target,
        )
}

/** Le magasin d'images n'est pas l'objet de ces tests : toute utilisation est une erreur. */
private object NoImageStore : com.topo.core.domain.repository.BlocImageStore {
    override suspend fun createCaptureTarget() = error("inutilise")
    override fun relativePathOf(file: java.io.File) = error("inutilise")
    override fun resolve(relativePath: String) = error("inutilise")
    override suspend fun import(source: () -> java.io.InputStream) = error("inutilise")
    override suspend fun delete(relativePath: String) = error("inutilise")
    override suspend fun readDimensions(relativePath: String) = error("inutilise")
}
