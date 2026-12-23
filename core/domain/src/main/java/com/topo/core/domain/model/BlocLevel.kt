package com.topo.core.domain.model

/** Difficulte d'un bloc : une couleur du circuit, ou une cotation dans son echelle. */
sealed interface BlocLevel {
    val colorId: String?

    data class Color(override val colorId: String) : BlocLevel

    /** @param colorId couleur equivalente, si l'echelle en a une (cf. [GradeScale.colorOf]). */
    data class Grade(val grade: String, val scale: GradeScale, override val colorId: String?) : BlocLevel
}

/** Difficulte que porte ce bloc : sa cotation s'il en a une, sinon sa couleur. */
val Bloc.level: BlocLevel?
    get() {
        val grade = grade
        val scale = gradeScale
        val colorId = colorId
        return when {
            grade != null && scale != null -> BlocLevel.Grade(grade, scale, colorId)
            colorId != null -> BlocLevel.Color(colorId)
            else -> null
        }
    }

/** true si ce bloc porte exactement cette difficulte. */
fun Bloc.isAt(level: BlocLevel): Boolean = when (level) {
    is BlocLevel.Color -> colorId == level.colorId
    is BlocLevel.Grade -> gradeIn(level.scale) == level.grade
}
