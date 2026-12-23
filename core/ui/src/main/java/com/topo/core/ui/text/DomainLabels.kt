package com.topo.core.ui.text

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.topo.core.domain.model.DifficultyDisplay
import com.topo.core.domain.model.Feel
import com.topo.core.domain.model.GradeScale
import com.topo.core.ui.R

/**
 * Libelles affiches des enumerations du domaine.
 *
 * Ici et non dans le domaine : un module JVM pur n'a pas acces aux ressources
 * Android, et un texte d'interface code en dur dans le domaine ne pourrait etre
 * ni accentue proprement ni traduit. Un seul endroit pour tous les ecrans qui
 * les affichent.
 */
@get:StringRes
val GradeScale.labelRes: Int
    get() = when (this) {
        GradeScale.FRENCH -> R.string.grade_scale_french
        GradeScale.V_SCALE -> R.string.grade_scale_v
        GradeScale.CLIMB_UP -> R.string.grade_scale_climb_up
    }

/**
 * Une cotation telle qu'on la lit hors de son selecteur. Un niveau de salle n'est
 * qu'un chiffre : seul a cote d'un compte, « 2 » ne se distinguerait pas de lui.
 */
@Composable
fun gradeLabel(grade: String, scale: GradeScale): String =
    if (scale == GradeScale.CLIMB_UP) stringResource(R.string.grade_climb_up_level, grade) else grade

@get:StringRes
val Feel.labelRes: Int
    get() = when (this) {
        Feel.EASY -> R.string.feel_easy
        Feel.FAIR -> R.string.feel_fair
        Feel.HARD -> R.string.feel_hard
    }

@get:StringRes
val DifficultyDisplay.labelRes: Int
    get() = when (this) {
        DifficultyDisplay.COLOR -> R.string.difficulty_display_color
        DifficultyDisplay.GRADE -> R.string.difficulty_display_grade
    }
