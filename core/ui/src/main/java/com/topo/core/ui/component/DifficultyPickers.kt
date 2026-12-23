package com.topo.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.topo.core.domain.model.AppSettings
import com.topo.core.domain.model.Bloc
import com.topo.core.domain.model.CircuitColor
import com.topo.core.domain.model.DifficultyDisplay
import com.topo.core.domain.model.Feel
import com.topo.core.domain.model.GradeScale
import com.topo.core.ui.R
import com.topo.core.ui.text.gradeLabel
import com.topo.core.ui.text.labelRes
import com.topo.core.ui.theme.TopoTheme
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState

// Selecteurs de difficulte d'un bloc : couleur du circuit (celle des fleches de
// depart) et cotation chiffree. Partages par la fiche de progression de la seance
// et par l'etape de difficulte qui suit la photo d'un bloc : deux ecrans, un seul
// endroit ou le choix se dessine.

/**
 * Les deux selecteurs, celui choisi dans les reglages en premier : la salle etiquette
 * une couleur, le grimpeur estime une cotation, ce sont deux informations distinctes.
 * Sauf dans une echelle qui dit aussi la couleur : un seul selecteur suffit.
 */
@Composable
fun DifficultyPickers(
    bloc: Bloc,
    settings: AppSettings,
    circuit: List<CircuitColor>,
    onColorChange: (String?) -> Unit,
    onGradeChange: (String?) -> Unit,
) {
    val scale = settings.gradeScale
    val colorFirst = settings.difficultyDisplay == DifficultyDisplay.COLOR
    if (!scale.hasColors && colorFirst) CircuitColorPicker(circuit, bloc.colorId, onColorChange)
    if (scale.hasColors) {
        LevelPicker(scale, circuit, bloc.gradeIn(scale)?.let(scale::levelOf), onGradeChange)
    } else {
        GradePicker(scale, bloc.gradeIn(scale), onGradeChange)
    }
    if (!scale.hasColors && !colorFirst) CircuitColorPicker(circuit, bloc.colorId, onColorChange)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CircuitColorPicker(
    circuit: List<CircuitColor>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Eyebrow(stringResource(R.string.difficulty_circuit), color = TopoTheme.colors.ink2)
        if (circuit.isEmpty()) {
            TopoText(
                text = stringResource(R.string.difficulty_circuit_empty),
                style = TopoTheme.type.bodySmall,
                color = TopoTheme.colors.ink2,
            )
            return@Column
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            circuit.forEach { color ->
                Tag(
                    text = color.name,
                    selected = color.id == selectedId,
                    onClick = { onSelect(color.id.takeIf { it != selectedId }) },
                    leading = { ColorDot(Color(color.argb)) },
                )
            }
        }
    }
}

/**
 * Cotation chiffree, en rangee ordonnee et defilante.
 *
 * Des etiquettes plutot qu'un champ texte : aucune faute de frappe possible — et
 * une cotation mal orthographiee serait un niveau de plus dans les statistiques —
 * tandis que l'echelle devient visible dans son ordre.
 */
@Composable
private fun GradePicker(
    gradeScale: GradeScale,
    selectedGrade: String?,
    onSelect: (String?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Eyebrow(
            stringResource(R.string.difficulty_grade, stringResource(gradeScale.labelRes)),
            color = TopoTheme.colors.ink2,
        )
        // Ouverte sur la cotation choisie, avec deux crans avant elle : sur un ecran
        // etroit, un 7A tombait hors champ et rien ne disait que la rangee defile.
        val selectedIndex = gradeScale.grades.indexOf(selectedGrade)
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = (selectedIndex - 2).coerceAtLeast(0))
        LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(gradeScale.grades) { grade ->
                Tag(
                    text = grade,
                    selected = grade == selectedGrade,
                    onClick = { onSelect(grade.takeIf { it != selectedGrade }) },
                )
            }
        }
    }
}

/**
 * Niveaux de salle sur deux lignes de cases egales, 1 a 5 puis 6 a 9 : 8-9 tombe sous
 * 3-4, et les cases sont larges pour le pouce. Deux niveaux d'une meme couleur partagent
 * un cadre, leur pastille entre eux.
 */
@Composable
private fun LevelPicker(
    scale: GradeScale,
    circuit: List<CircuitColor>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Eyebrow(stringResource(R.string.difficulty_level, stringResource(scale.labelRes)), color = TopoTheme.colors.ink2)
        scale.levelsByColor(circuit)
            .groupBy { (_, levels) -> scale.levels.indexOf(levels.first()) / LEVELS_PER_ROW }
            .values
            .forEach { groups ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    groups.forEach { (color, levels) ->
                        LevelGroup(scale, color, levels, selected, onSelect, Modifier.weight(levels.size.toFloat()))
                    }
                    val missing = LEVELS_PER_ROW - groups.sumOf { it.second.size }
                    if (missing > 0) Spacer(Modifier.weight(missing.toFloat()))
                }
            }
    }
}

/** Un cadre par couleur. Il est dessine sur 36 dp ; chaque chiffre se touche sur 48, comme [Tag]. */
@Composable
private fun LevelGroup(
    scale: GradeScale,
    color: CircuitColor?,
    levels: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier,
) {
    val colors = TopoTheme.colors
    val isPair = levels.size > 1
    Box(
        modifier.drawWithContent {
            drawContent()
            val inset = 6.dp.toPx()
            drawRoundRect(
                colors.ink,
                topLeft = Offset(0f, inset),
                size = Size(size.width, size.height - 2 * inset),
                cornerRadius = CornerRadius(2.dp.toPx()),
                style = Stroke(1.dp.toPx()),
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        Row {
            levels.forEach { level ->
                val isSelected = level == selected
                val label = gradeLabel(level, scale)
                Box(
                    Modifier
                        .weight(1f)
                        .height(48.dp)
                        .selectable(isSelected, role = Role.RadioButton) { onSelect(level.takeIf { !isSelected }) }
                        .semantics { contentDescription = listOfNotNull(label, color?.name).joinToString() }
                        .padding(vertical = 6.dp)
                        .background(if (isSelected) colors.ink else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!isPair && color != null) ColorDot(Color(color.argb))
                        TopoText(level, style = TopoTheme.type.cote, color = if (isSelected) colors.onInk else colors.ink)
                    }
                }
            }
        }
        // A cheval sur les deux cases, detouree de papier : elle reste lisible quand l'une est choisie.
        if (isPair && color != null) {
            Box(Modifier.background(colors.paper, CircleShape).padding(3.dp)) { ColorDot(Color(color.argb)) }
        }
    }
}

private const val LEVELS_PER_ROW = 5

/**
 * Ressenti face au niveau de la salle : « pour un 5, c'etait facile, normal ou dur ».
 * Absent tant qu'aucun niveau n'est choisi, et dans une echelle ou la cotation est deja
 * l'avis du grimpeur.
 */
@Composable
fun FeelPicker(grade: String?, scale: GradeScale, onGradeChange: (String?) -> Unit) {
    if (grade == null || !scale.hasColors) return
    val level = scale.levelOf(grade)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Eyebrow(stringResource(R.string.difficulty_feel, level), color = TopoTheme.colors.ink2)
        SegmentedChoice(
            options = Feel.entries.map { stringResource(it.labelRes) },
            selectedIndex = scale.feelOf(grade).ordinal,
            onSelect = { onGradeChange(level + Feel.entries[it].suffix) },
        )
    }
}

/**
 * Pastille de couleur du circuit. Cerclee d'encre : un circuit a souvent du blanc
 * ET du noir, et l'une des deux disparaitrait sinon sur le papier.
 */
@Composable
fun ColorDot(color: Color, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 12.dp) {
    Box(
        modifier
            .size(size)
            .background(color, CircleShape)
            .border(1.dp, TopoTheme.colors.ink.copy(alpha = 0.5f), CircleShape),
    )
}
