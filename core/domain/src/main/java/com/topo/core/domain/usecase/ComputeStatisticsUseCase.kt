package com.topo.core.domain.usecase

import com.topo.core.domain.model.Bloc
import com.topo.core.domain.model.BlocStatus
import com.topo.core.domain.model.CircuitColor
import com.topo.core.domain.model.ClimbingStatistics
import com.topo.core.domain.model.DifficultyBucket
import com.topo.core.domain.model.GradeScale
import com.topo.core.domain.model.MonthBucket
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject

/**
 * Agrege une collection de blocs en statistiques de progression.
 *
 * Fonction PURE, sans acces aux donnees : elle recoit les blocs deja charges.
 * Consequence directe, elle se teste sur JVM en millisecondes, alors qu'un
 * calcul cable sur la base aurait exige un emulateur pour chaque cas limite.
 *
 * Le calcul se fait en Kotlin et non en SQL, contrairement aux compteurs de
 * seances : ici les regles sont metier (un flash compte parmi les reussites,
 * les deux echelles ne se melangent pas) et changeront plus souvent que le
 * schema. En SQL elles seraient dispersees dans des requetes intestables.
 */
class ComputeStatisticsUseCase @Inject constructor() {

    /**
     * @param scale echelle choisie dans les reglages. Les cotations des autres echelles
     *        sont laissees de cote : un rang francais et un rang V ne se comparent pas.
     */
    operator fun invoke(
        blocs: List<Bloc>,
        circuit: List<CircuitColor>,
        scale: GradeScale,
        zone: ZoneId = ZoneId.systemDefault(),
        now: Instant = Instant.now(),
    ): ClimbingStatistics {
        if (blocs.isEmpty()) return ClimbingStatistics.Empty

        val sent = blocs.filter { it.status.isSent }
        val colorsById = circuit.associateBy(CircuitColor::id)

        return ClimbingStatistics(
            blocCount = blocs.size,
            sentCount = sent.size,
            flashCount = blocs.count { it.status == BlocStatus.FLASHED },
            totalAttempts = blocs.sumOf(Bloc::attempts),
            countedSends = sent.count { it.attempts > 0 },
            // Le meilleur niveau se lit sur les blocs REUSSIS : avoir essaye un
            // 8A ne fait pas de soi un grimpeur de 8A.
            bestGrade = sent.bestGrade(scale),
            bestColor = sent.bestColor(colorsById),
            gradeBuckets = gradeBuckets(blocs, circuit, scale),
            colorBuckets = colorBuckets(blocs, circuit),
            months = months(sent, colorsById, scale, zone, YearMonth.from(now.atZone(zone))),
        )
    }

    private fun List<Bloc>.bestGrade(scale: GradeScale): String? =
        mapNotNull { it.gradeIn(scale) }.maxByOrNull { scale.rankOf(it) ?: -1 }

    private fun List<Bloc>.bestColor(colorsById: Map<String, CircuitColor>): CircuitColor? =
        mapNotNull { colorsById[it.colorId] }.maxByOrNull(CircuitColor::rank)

    /**
     * Les derniers mois, a la date de la REUSSITE et dans le fuseau du telephone. Un
     * mois sans grimper garde sa colonne : le masquer rapprocherait deux mois
     * eloignes. Un seul mois ne montre aucune evolution : rien n'est rendu.
     */
    private fun months(
        sent: List<Bloc>,
        colorsById: Map<String, CircuitColor>,
        scale: GradeScale,
        zone: ZoneId,
        current: YearMonth,
    ): List<MonthBucket> {
        val byMonth = sent.filter { it.sentAt != null }
            .groupBy { YearMonth.from(Instant.ofEpochMilli(it.sentAt!!).atZone(zone)) }
        val first = byMonth.keys.minOrNull() ?: return emptyList()
        val shown = (SHOWN_MONTHS - 1L downTo 0L).map(current::minusMonths).filter { it >= first }
        if (shown.size < 2 || shown.none(byMonth::containsKey)) return emptyList()
        return shown.map { month ->
            val blocs = byMonth[month].orEmpty()
            MonthBucket(month, blocs.size, blocs.bestColor(colorsById), blocs.bestGrade(scale))
        }
    }

    /**
     * Une barre par cotation REPRESENTEE, pas par cotation existante : afficher
     * les 24 crans de l'echelle francaise pour trois blocs noierait le signal.
     */
    private fun gradeBuckets(
        blocs: List<Bloc>,
        circuit: List<CircuitColor>,
        scale: GradeScale,
    ): List<DifficultyBucket> {
        val byGrade = blocs.groupBy { it.gradeIn(scale) }
        return scale.grades.mapIndexedNotNull { rank, label ->
            val group = byGrade[label] ?: return@mapIndexedNotNull null
            DifficultyBucket(
                label = label,
                rank = rank,
                argb = scale.colorOf(label, circuit)?.argb,
                total = group.size,
                sent = group.count { it.status.isSent },
            )
        }
    }

    /**
     * Seules les couleurs tentees sont representees : sur l'appareil, six lignes
     * a 0/0 sur sept noyaient la seule qui disait quelque chose.
     *
     * Les blocs sans couleur, ou dont la couleur a quitte le circuit, ferment la
     * liste dans un seau a part ([DifficultyBucket.argb] nul) : sans lui, les
     * barres ne totalisaient pas les chiffres du haut de page, et un bloc reussi
     * semblait perdu.
     */
    private fun colorBuckets(blocs: List<Bloc>, circuit: List<CircuitColor>): List<DifficultyBucket> {
        if (circuit.isEmpty()) return emptyList()
        val circuitIds = circuit.mapTo(HashSet(), CircuitColor::id)
        val (colored, uncolored) = blocs.partition { it.colorId in circuitIds }
        val byColor = colored.groupBy { it.colorId }
        val buckets = circuit.sortedBy(CircuitColor::rank).mapNotNull { color ->
            val group = byColor[color.id] ?: return@mapNotNull null
            DifficultyBucket(
                label = color.name,
                rank = color.rank,
                argb = color.argb,
                total = group.size,
                sent = group.count { it.status.isSent },
            )
        }
        if (uncolored.isEmpty()) return buckets
        return buckets + DifficultyBucket(
            // Libelle porte par l'ecran : le domaine ne fabrique aucun texte affiche.
            label = "",
            rank = Int.MAX_VALUE,
            argb = null,
            total = uncolored.size,
            sent = uncolored.count { it.status.isSent },
        )
    }

    private companion object {
        /** Six colonnes : ce qui reste lisible, meilleur niveau compris, sur un ecran de 320 dp. */
        const val SHOWN_MONTHS = 6
    }
}
