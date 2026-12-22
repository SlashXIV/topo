package com.topo.core.domain.model

/** Difficulte d'un bloc : une couleur du circuit, ou une cotation dans son echelle. */
sealed interface BlocLevel {
    data class Color(val colorId: String) : BlocLevel
    data class Grade(val grade: String, val scale: GradeScale) : BlocLevel
}

/** true si ce bloc porte exactement cette difficulte. */
fun Bloc.isAt(level: BlocLevel): Boolean = when (level) {
    is BlocLevel.Color -> colorId == level.colorId
    is BlocLevel.Grade -> gradeIn(level.scale) == level.grade
}
