package com.topo.core.domain

import com.topo.core.domain.model.Bloc
import com.topo.core.domain.model.BlocStatus
import com.topo.core.domain.model.CircuitColor
import com.topo.core.domain.model.GradeScale
import com.topo.core.domain.usecase.ComputeStatisticsUseCase
import com.google.common.truth.Truth.assertThat
import java.time.Instant
import java.time.ZoneId
import org.junit.Test

class ComputeStatisticsUseCaseTest {

    private fun compute(
        blocs: List<Bloc>,
        circuit: List<CircuitColor>,
        scale: GradeScale = GradeScale.FRENCH,
        now: String = "2027-01-15T12:00:00Z",
    ) = ComputeStatisticsUseCase()(blocs, circuit, scale, ZoneId.of("Europe/Paris"), Instant.parse(now))

    private val circuit = listOf(
        CircuitColor("jaune", "Jaune", 0xFFF2C14E.toInt(), 0),
        CircuitColor("vert", "Vert", 0xFF5FAD56.toInt(), 1),
        CircuitColor("bleu", "Bleu", 0xFF2E86AB.toInt(), 2),
    )

    @Test
    fun `an empty log yields empty statistics`() {
        val stats = compute(emptyList(), circuit)

        assertThat(stats.isEmpty).isTrue()
        assertThat(stats.attemptsPerSend).isNull()
    }

    @Test
    fun `the best grade comes from sent blocs only`() {
        val stats = compute(
            listOf(
                bloc(grade = "6A", status = BlocStatus.SENT),
                // Un 8A essaye sans succes ne fait pas de soi un grimpeur de 8A.
                bloc(grade = "8A", status = BlocStatus.WORKING),
                bloc(grade = "7A", status = BlocStatus.FLASHED),
            ),
            circuit,
        )

        assertThat(stats.bestGrade).isEqualTo("7A")
    }

    @Test
    fun `the flash rate is measured among sends, not among all blocs`() {
        val stats = compute(
            listOf(
                bloc(status = BlocStatus.FLASHED),
                bloc(status = BlocStatus.SENT),
                bloc(status = BlocStatus.PROJECT),
                bloc(status = BlocStatus.PROJECT),
            ),
            circuit,
        )

        // 1 flash sur 2 reussites. Rapporte aux 4 blocs, le taux tomberait a 25 %
        // et penaliserait le fait d'ouvrir des projets difficiles.
        assertThat(stats.flashRate).isWithin(0.001f).of(0.5f)
        assertThat(stats.successRate).isWithin(0.001f).of(0.5f)
    }

    @Test
    fun `grade buckets are ordered by difficulty, not alphabetically`() {
        val stats = compute(
            listOf(
                bloc(grade = "V10", scale = GradeScale.V_SCALE),
                bloc(grade = "V9", scale = GradeScale.V_SCALE),
                bloc(grade = "V2", scale = GradeScale.V_SCALE),
            ),
            circuit,
            GradeScale.V_SCALE,
        )

        // Le piege du tri textuel : « V10 » precede « V9 » en alphabetique.
        assertThat(stats.gradeBuckets.map { it.label })
            .containsExactly("V2", "V9", "V10").inOrder()
    }

    /** « 4 » existe dans les deux echelles, et un 9 de salle n'est pas au-dessus d'un 7A. */
    @Test
    fun `grades of another scale are never mixed in`() {
        val blocs = listOf(
            bloc(grade = "4", status = BlocStatus.SENT),
            bloc(grade = "7A", status = BlocStatus.SENT),
            bloc(grade = "4", scale = GradeScale.CLIMB_UP, status = BlocStatus.SENT),
            bloc(grade = "5", scale = GradeScale.CLIMB_UP, status = BlocStatus.SENT),
        )

        val gym = compute(blocs, circuit, GradeScale.CLIMB_UP)
        assertThat(gym.bestGrade).isEqualTo("5")
        assertThat(gym.gradeBuckets.map { it.label to it.total }).containsExactly("4" to 1, "5" to 1).inOrder()

        val french = compute(blocs, circuit, GradeScale.FRENCH)
        assertThat(french.bestGrade).isEqualTo("7A")
        assertThat(french.gradeBuckets.map { it.label to it.total }).containsExactly("4" to 1, "7A" to 1).inOrder()
    }

    /** Tous les 5 ne se valent pas : les faciles passent, les durs resistent, et ca se voit. */
    @Test
    fun `a level splits by feel`() {
        val stats = compute(
            listOf(
                bloc(grade = "5+", scale = GradeScale.CLIMB_UP, status = BlocStatus.WORKING),
                bloc(grade = "5", scale = GradeScale.CLIMB_UP, status = BlocStatus.SENT),
                bloc(grade = "5−", scale = GradeScale.CLIMB_UP, status = BlocStatus.FLASHED),
            ),
            circuit,
            GradeScale.CLIMB_UP,
        )

        assertThat(stats.gradeBuckets.map { Triple(it.label, it.sent, it.total) })
            .containsExactly(Triple("5−", 1, 1), Triple("5", 1, 1), Triple("5+", 0, 1)).inOrder()
        assertThat(stats.bestGrade).isEqualTo("5")
    }

    @Test
    fun `only represented grades get a bucket`() {
        val stats = compute(listOf(bloc(grade = "7A"), bloc(grade = "7A")), circuit)

        // Afficher les 24 crans de l'echelle pour deux blocs noierait le signal.
        assertThat(stats.gradeBuckets).hasSize(1)
        assertThat(stats.gradeBuckets.single().total).isEqualTo(2)
    }

    @Test
    fun `untried colours are left out, in circuit order`() {
        val stats = compute(
            listOf(bloc(colorId = "bleu", status = BlocStatus.WORKING), bloc(colorId = "jaune", status = BlocStatus.SENT)),
            circuit,
        )

        assertThat(stats.colorBuckets.map { it.label }).containsExactly("Jaune", "Bleu").inOrder()
    }

    /**
     * Le jeu des captures du 2026-11-02, Villenave et Merignac : six violets dont
     * deux reussis, et un bloc sans couleur flashe. Les metriques disaient 3
     * reussis quand la seule barre disait 2/6 ; le seau « sans couleur » remet
     * les barres d'accord avec les chiffres.
     */
    @Test
    fun `colour bars add up to the headline figures, uncoloured blocs included`() {
        val violet = CircuitColor(id = "violet", name = "Violet", argb = 0xFF8E6C99.toInt(), rank = 3)
        val blocs = listOf(
            bloc(colorId = "violet", status = BlocStatus.FLASHED, attempts = 1),
            bloc(colorId = "violet", status = BlocStatus.FLASHED, attempts = 1),
            bloc(colorId = "violet", status = BlocStatus.WORKING, attempts = 4),
            bloc(colorId = "violet", status = BlocStatus.WORKING, attempts = 2),
            bloc(colorId = "violet", status = BlocStatus.PROJECT),
            bloc(colorId = "violet", status = BlocStatus.PROJECT),
            bloc(colorId = null, status = BlocStatus.FLASHED, attempts = 1),
        )

        val stats = compute(blocs, circuit + violet)

        assertThat(stats.blocCount).isEqualTo(7)
        assertThat(stats.sentCount).isEqualTo(3)
        assertThat(stats.flashCount).isEqualTo(3)
        assertThat(stats.colorBuckets.map { Triple(it.argb, it.sent, it.total) })
            .containsExactly(Triple(violet.argb, 2, 6), Triple(null, 1, 1)).inOrder()
        assertThat(stats.colorBuckets.sumOf { it.total }).isEqualTo(stats.blocCount)
        assertThat(stats.colorBuckets.sumOf { it.sent }).isEqualTo(stats.sentCount)
    }

    @Test
    fun `a colour removed from the circuit counts as uncoloured`() {
        val stats = compute(listOf(bloc(colorId = "retiree", status = BlocStatus.SENT)), circuit)

        assertThat(stats.colorBuckets.single().argb).isNull()
        assertThat(stats.colorBuckets.single().sent).isEqualTo(1)
    }

    @Test
    fun `the best colour follows the circuit order, not the insertion order`() {
        val stats = compute(
            listOf(
                bloc(colorId = "bleu", status = BlocStatus.SENT),
                bloc(colorId = "jaune", status = BlocStatus.SENT),
            ),
            circuit,
        )

        assertThat(stats.bestColor?.name).isEqualTo("Bleu")
    }

    @Test
    fun `attempts per send averages over sends`() {
        val stats = compute(
            listOf(
                bloc(status = BlocStatus.SENT, attempts = 3),
                bloc(status = BlocStatus.SENT, attempts = 5),
                bloc(status = BlocStatus.PROJECT, attempts = 2),
            ),
            circuit,
        )

        // 10 essais au total pour 2 reussites.
        assertThat(stats.attemptsPerSend).isWithin(0.01f).of(5f)
    }

    /** Un bloc note « reussi » sans compter ses essais ne prouve pas qu'il en a fallu zero. */
    @Test
    fun `sends without counted attempts do not lower the average`() {
        val stats = compute(
            listOf(bloc(status = BlocStatus.SENT, attempts = 4), bloc(status = BlocStatus.SENT, attempts = 0)),
            circuit,
        )

        assertThat(stats.attemptsPerSend).isWithin(0.01f).of(4f)
    }

    @Test
    fun `months run across the new year and keep the empty ones`() {
        val stats = compute(
            listOf(
                sentOn("2026-11-10T18:00:00Z", colorId = "vert"),
                sentOn("2026-11-20T18:00:00Z", colorId = "bleu"),
                sentOn("2027-01-05T18:00:00Z", colorId = "jaune"),
            ),
            circuit,
        )

        assertThat(stats.months.map { Triple(it.month.toString(), it.sent, it.bestColor?.name) }).containsExactly(
            Triple("2026-11", 2, "Bleu"),
            Triple("2026-12", 0, null),
            Triple("2027-01", 1, "Jaune"),
        ).inOrder()
    }

    /** 23 h 30 UTC le 30 novembre, c'est deja decembre a Paris. */
    @Test
    fun `a send belongs to the month of the phone's time zone`() {
        val stats = compute(listOf(sentOn("2026-11-30T23:30:00Z")), circuit)

        assertThat(stats.months.map { it.month.toString() to it.sent })
            .containsExactly("2026-12" to 1, "2027-01" to 0).inOrder()
    }

    @Test
    fun `only the last six months are shown, and a single month is no trend`() {
        val old = compute(listOf(sentOn("2026-01-10T12:00:00Z"), sentOn("2026-10-10T12:00:00Z")), circuit)
        assertThat(old.months.map { it.month.toString() }.first()).isEqualTo("2026-08")
        assertThat(old.months).hasSize(6)

        assertThat(compute(listOf(sentOn("2027-01-02T12:00:00Z")), circuit).months).isEmpty()
    }

    private fun sentOn(instant: String, colorId: String? = null) =
        bloc(status = BlocStatus.FLASHED, colorId = colorId).copy(sentAt = Instant.parse(instant).toEpochMilli())

    private fun bloc(
        grade: String? = null,
        scale: GradeScale = GradeScale.FRENCH,
        colorId: String? = null,
        status: BlocStatus = BlocStatus.PROJECT,
        attempts: Int = 0,
    ) = Bloc(
        id = "b${counter++}",
        sessionId = "s1",
        imagePath = "m.jpg",
        imageWidth = 300,
        imageHeight = 400,
        grade = grade,
        gradeScale = grade?.let { scale },
        colorId = colorId,
        status = status,
        attempts = attempts,
        sentAt = null,
        feeling = null,
        createdAt = 0L,
    )

    private companion object { var counter = 0 }
}
