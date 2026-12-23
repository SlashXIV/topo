package com.topo.core.domain

import com.topo.core.domain.model.CircuitColor
import com.topo.core.domain.model.Feel
import com.topo.core.domain.model.GradeScale
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Echelles de cotation.
 *
 * L'interet de ces listes est d'etre ORDONNEES : c'est ce qui rendra les
 * statistiques de progression possibles, la ou un champ texte libre ne se trie
 * pas. Ces tests verrouillent l'ordre et la resolution d'une etiquette.
 */
class GradeScaleTest {

    @Test
    fun `french grades are ordered from easiest to hardest`() {
        val french = GradeScale.FRENCH

        assertThat(french.rankOf("6A")).isLessThan(french.rankOf("6A+"))
        assertThat(french.rankOf("6A+")).isLessThan(french.rankOf("6B"))
        assertThat(french.rankOf("6C+")).isLessThan(french.rankOf("7A"))
        assertThat(french.rankOf("7C+")).isLessThan(french.rankOf("8A"))
    }

    @Test
    fun `v grades order numerically rather than alphabetically`() {
        val v = GradeScale.V_SCALE

        // Le piege du tri alphabetique : "V10" precede "V9" en texte. L'ordre
        // vient de la liste, jamais d'une comparaison de chaines.
        assertThat(v.rankOf("V9")).isLessThan(v.rankOf("V10"))
        assertThat(v.rankOf("V2")).isLessThan(v.rankOf("V10"))
    }

    @Test
    fun `an unknown label has no rank`() {
        // Null plutot que 0 : un bloc cote dans une echelle puis relu dans
        // l'autre ne doit pas se retrouver classe le plus facile de la liste.
        assertThat(GradeScale.FRENCH.rankOf("V5")).isNull()
        assertThat(GradeScale.V_SCALE.rankOf("7A")).isNull()
        assertThat(GradeScale.FRENCH.rankOf("7a")).isNull()
    }

    @Test
    fun `gym levels run from 1 to 9`() {
        assertThat(GradeScale.CLIMB_UP.levels).containsExactlyElementsIn((1..9).map(Int::toString)).inOrder()
        assertThat(GradeScale.FRENCH.levels).isEqualTo(GradeScale.FRENCH.grades)
    }

    /** Un 5 dur reste un 5 : sous le 6 le plus facile, et toujours violet. */
    @Test
    fun `a feel ranks inside its level and never changes it`() {
        val scale = GradeScale.CLIMB_UP
        assertThat(listOf("6−", "5+", "5", "5−").sortedBy(scale::rankOf)).containsExactly("5−", "5", "5+", "6−").inOrder()
        assertThat(scale.levelOf("5+")).isEqualTo("5")
        assertThat(listOf("5−", "5", "5+").map(scale::feelOf)).containsExactly(Feel.EASY, Feel.FAIR, Feel.HARD).inOrder()

        val circuit = listOf(CircuitColor("violet", "Violet", 0, 0))
        assertThat(listOf("5−", "5", "5+").map { scale.colorOf(it, circuit)?.id }.distinct()).containsExactly("violet")
        // Le « + » francais fait partie de la cotation.
        assertThat(GradeScale.FRENCH.levelOf("6A+")).isEqualTo("6A+")
    }

    @Test
    fun `levels are grouped by colour, and stay apart without one`() {
        val circuit = listOf(CircuitColor("bleu", "Bleu", 0, 0))

        val groups = GradeScale.CLIMB_UP.levelsByColor(circuit)

        assertThat(groups.first { it.first != null }.second).containsExactly("3", "4").inOrder()
        assertThat(groups.filter { it.first == null }.map { it.second.size }.distinct()).containsExactly(1)
        assertThat(groups.flatMap { it.second }).isEqualTo(GradeScale.CLIMB_UP.levels)
    }

    /** Equivalence donnee par les grimpeurs de la salle : deux niveaux partagent le bleu, et le noir. */
    @Test
    fun `each gym level has its circuit colour`() {
        val circuit = listOf("Jaune", "vert", "Bleu", "Violet", "Rouge", "Blanc", "Noir")
            .mapIndexed { rank, name -> CircuitColor(name.lowercase(), name, 0, rank) }

        assertThat(GradeScale.CLIMB_UP.levels.map { GradeScale.CLIMB_UP.colorOf(it, circuit)?.id })
            .containsExactly("jaune", "vert", "bleu", "bleu", "violet", "rouge", "blanc", "noir", "noir").inOrder()
        assertThat(GradeScale.CLIMB_UP.colorOf("5", circuit.filterNot { it.id == "violet" })).isNull()
        assertThat(GradeScale.FRENCH.colorOf("6A", circuit)).isNull()
    }

    @Test
    fun `a gym level brings its colour along, a personal grade leaves it alone`() {
        val circuit = listOf(CircuitColor("violet", "Violet", 0, 0), CircuitColor("rouge", "Rouge", 0, 1))
        val bloc = testBloc().copy(colorId = "rouge")

        val level = bloc.withGrade("5", GradeScale.CLIMB_UP, circuit)
        assertThat(level.colorId).isEqualTo("violet")
        assertThat(level.gradeIn(GradeScale.CLIMB_UP)).isEqualTo("5")
        val cleared = level.withGrade(null, GradeScale.CLIMB_UP, circuit)
        assertThat(listOf(cleared.grade, cleared.gradeScale, cleared.colorId)).containsExactly(null, null, null)

        assertThat(bloc.withGrade("6B", GradeScale.FRENCH, circuit).colorId).isEqualTo("rouge")
        assertThat(bloc.withGrade(null, GradeScale.FRENCH, circuit).colorId).isEqualTo("rouge")
    }

    @Test
    fun `each scale lists every label once`() {
        GradeScale.entries.forEach { scale ->
            assertThat(scale.grades).containsNoDuplicates()
            assertThat(scale.grades).isNotEmpty()
        }
    }

    /** Les ordinaux sont persistes dans la colonne `grade_scale`. */
    @Test
    fun `persisted scale ordinals are frozen`() {
        assertThat(GradeScale.FRENCH.ordinal).isEqualTo(0)
        assertThat(GradeScale.V_SCALE.ordinal).isEqualTo(1)
        assertThat(GradeScale.CLIMB_UP.ordinal).isEqualTo(2)
    }
}
