package com.topo.core.domain.model

/** Difficulte d'un bloc : une couleur du circuit, ou une cotation dans son echelle. */
sealed interface BlocLevel {
    val colorId: String?

    data class Color(override val colorId: String) : BlocLevel

    /** @param colorId couleur equivalente, si l'echelle en a une (cf. [GradeScale.colorOf]). */
    data class Grade(val grade: String, val scale: GradeScale, override val colorId: String?) : BlocLevel
}

/** true si ce bloc porte exactement cette difficulte. */
fun Bloc.isAt(level: BlocLevel): Boolean = when (level) {
    is BlocLevel.Color -> colorId == level.colorId
    is BlocLevel.Grade -> gradeIn(level.scale) == level.grade
}
