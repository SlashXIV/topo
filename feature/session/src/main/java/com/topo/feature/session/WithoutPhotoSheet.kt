package com.topo.feature.session

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.topo.core.domain.model.AppSettings
import com.topo.core.domain.model.Bloc
import com.topo.core.domain.model.BlocLevel
import com.topo.core.domain.model.BlocStatus
import com.topo.core.domain.model.CircuitColor
import com.topo.core.domain.model.DifficultyDisplay
import com.topo.core.domain.model.isAt
import com.topo.core.domain.model.level
import com.topo.core.ui.component.ColorDot
import com.topo.core.ui.component.Eyebrow
import com.topo.core.ui.component.IconAction
import com.topo.core.ui.component.Rule
import com.topo.core.ui.component.SegmentedChoice
import com.topo.core.ui.component.TopoIcon
import com.topo.core.ui.component.TopoIcons
import com.topo.core.ui.component.TopoSheet
import com.topo.core.ui.component.TopoText
import com.topo.core.ui.component.UppercaseText
import com.topo.core.ui.motion.rememberHaptics
import com.topo.core.ui.text.gradeLabel
import com.topo.core.ui.theme.TopoTheme
import com.topo.core.ui.R as CoreR

const val WithoutPhotoSheetTestTag = "without-photo-sheet"

/** Flash d'abord : un bloc facile qu'on ne photographie pas passe le plus souvent du premier coup. */
private val LoggedStatuses = listOf(BlocStatus.FLASHED, BlocStatus.SENT)

/**
 * Compteur des blocs reussis sans photo, un niveau par ligne.
 *
 * Les blocs faciles s'enchainent : photographier chacun d'eux decourageait de les
 * noter, et les statistiques ne voyaient que les projets. Les lignes suivent la
 * difficulte mise en avant dans les reglages, couleurs ou cotations ; une echelle qui dit
 * aussi la couleur montre toujours ses niveaux.
 */
@Composable
internal fun WithoutPhotoSheet(
    blocs: List<Bloc>,
    settings: AppSettings,
    circuit: List<CircuitColor>,
    onAdd: (BlocLevel, BlocStatus) -> Unit,
    onRemove: (BlocLevel, BlocStatus) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = rememberHaptics()
    var statusIndex by rememberSaveable { mutableIntStateOf(0) }
    val status = LoggedStatuses[statusIndex]

    TopoSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag(WithoutPhotoSheetTestTag)) {
        UppercaseText(stringResource(R.string.session_without_photo), style = TopoTheme.type.posterSmall, maxLines = 2)
        TopoText(
            stringResource(R.string.session_without_photo_hint),
            style = TopoTheme.type.bodySmall,
            color = TopoTheme.colors.ink2,
        )
        SegmentedChoice(
            options = LoggedStatuses.map { stringResource(it.labelRes) },
            selectedIndex = statusIndex,
            onSelect = {
                haptics.tick()
                statusIndex = it
            },
        )
        val scale = settings.gradeScale
        val groups = if (scale.hasColors || settings.difficultyDisplay == DifficultyDisplay.GRADE) {
            scale.levelsByColor(circuit).map { (color, levels) ->
                color?.let { Color(it.argb) } to levels.map { BlocLevel.Grade(it, scale, color?.id) }
            }
        } else {
            circuit.map { Color(it.argb) to listOf(BlocLevel.Color(it.id)) }
        }
        // Comptes dans une autre echelle, avant un changement de reglage : sans leurs
        // lignes, ils pesaient dans les chiffres sans plus pouvoir etre retires.
        val others = blocs
            .filter { bloc -> groups.none { (_, levels) -> levels.any(bloc::isAt) } }
            .sortedBy { it.gradeScale?.grades?.indexOf(it.grade) }
            .mapNotNull(Bloc::level)
            .distinct()

        Column {
            if (groups.isEmpty()) {
                TopoText(
                    stringResource(CoreR.string.difficulty_circuit_empty),
                    style = TopoTheme.type.bodySmall,
                    color = TopoTheme.colors.ink2,
                )
            }
            groups.forEach { (dot, levels) -> LevelGroup(dot, levels, circuit, blocs, status, onAdd, onRemove) }
        }
        if (others.isNotEmpty()) {
            Column {
                Eyebrow(stringResource(R.string.session_without_photo_others), color = TopoTheme.colors.ink2)
                others.forEach { LevelGroup(null, listOf(it), circuit, blocs, status, onAdd, onRemove) }
            }
        }
    }
}

@Composable
private fun BlocLevel.label(circuit: List<CircuitColor>): String = when (this) {
    is BlocLevel.Color -> circuit.firstOrNull { it.id == colorId }?.name.orEmpty()
    is BlocLevel.Grade -> gradeLabel(grade, scale)
}

/** Les niveaux d'une couleur : une seule pastille, centree sur leurs lignes. */
@Composable
private fun LevelGroup(
    dot: Color?,
    levels: List<BlocLevel>,
    circuit: List<CircuitColor>,
    blocs: List<Bloc>,
    status: BlocStatus,
    onAdd: (BlocLevel, BlocStatus) -> Unit,
    onRemove: (BlocLevel, BlocStatus) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (dot != null) ColorDot(dot, size = 18.dp)
        Column(Modifier.weight(1f)) {
            levels.forEach { LevelRow(it, it.label(circuit), blocs, status, onAdd, onRemove) }
        }
    }
    Rule(color = TopoTheme.colors.rule)
}

@Composable
private fun LevelRow(
    level: BlocLevel,
    label: String,
    blocs: List<Bloc>,
    status: BlocStatus,
    onAdd: (BlocLevel, BlocStatus) -> Unit,
    onRemove: (BlocLevel, BlocStatus) -> Unit,
) {
    val haptics = rememberHaptics()
    val count = blocs.count { it.status == status && it.isAt(level) }
    val spoken = pluralStringResource(R.plurals.session_without_photo_level, count, label, count)
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TopoText(
            label,
            style = TopoTheme.type.body,
            // Le compte est lu avec le niveau, et relu apres chaque appui.
            modifier = Modifier.weight(1f).semantics {
                contentDescription = spoken
                liveRegion = LiveRegionMode.Polite
            },
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(
                TopoIcons.Remove,
                stringResource(R.string.session_without_photo_remove, label),
                onClick = {
                    haptics.tick()
                    onRemove(level, status)
                },
                enabled = count > 0,
            )
            TopoText(
                "$count",
                style = TopoTheme.type.cote.copy(fontSize = TopoTheme.type.body.fontSize),
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 32.dp).clearAndSetSemantics { },
            )
            IconAction(
                TopoIcons.Add,
                stringResource(R.string.session_without_photo_add, label),
                onClick = {
                    haptics.tick()
                    onAdd(level, status)
                },
            )
        }
    }
}

/** « Sans photo : Jaune (4) · Vert (6) », du plus facile au plus dur ; rouvre le compteur. */
@Composable
internal fun WithoutPhotoSummary(blocs: List<Bloc>, circuit: List<CircuitColor>, onClick: () -> Unit) {
    val colors = circuit.associateBy(CircuitColor::id)
    val unknown = stringResource(R.string.session_without_photo_uncolored)
    val levels = blocs
        .sortedWith(
            compareBy(
                { colors[it.colorId]?.rank ?: Int.MAX_VALUE },
                { it.gradeScale?.grades?.indexOf(it.grade) ?: Int.MAX_VALUE },
            ),
        )
        .map { bloc ->
            val scale = bloc.gradeScale
            val grade = bloc.grade
            if (grade != null && scale != null) gradeLabel(grade, scale) else colors[bloc.colorId]?.name ?: unknown
        }
        .groupingBy { it }
        .eachCount()
        .map { (label, count) -> stringResource(R.string.session_without_photo_count, label, count) }
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TopoText(
            stringResource(R.string.session_without_photo_summary, levels.joinToString(" · ")), // texte-technique : separateur
            style = TopoTheme.type.bodySmall,
            color = TopoTheme.colors.ink2,
            modifier = Modifier.weight(1f),
        )
        TopoIcon(TopoIcons.Add, contentDescription = null, tint = TopoTheme.colors.ink2, size = 20.dp)
    }
}
