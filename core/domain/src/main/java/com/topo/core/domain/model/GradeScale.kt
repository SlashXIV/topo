package com.topo.core.domain.model

/**
 * Echelle de cotation chiffree.
 *
 * POURQUOI UNE LISTE FIGEE PLUTOT QU'UN CHAMP TEXTE
 * -------------------------------------------------
 * La colonne `grade` existait depuis le premier sprint en texte libre, et n'a
 * jamais ete alimentee. C'est une chance : une cotation saisie librement est
 * inexploitable statistiquement. « 7A », « 7a » et « 7A ' » deviennent trois
 * niveaux distincts, et rien ne se trie — or trier est precisement ce que
 * demandent les statistiques de progression.
 *
 * Chaque echelle est donc une liste ORDONNEE d'etiquettes canoniques, et la
 * position dans cette liste donne le rang de difficulte. Un circuit de couleurs
 * fonctionne exactement pareil, a ceci pres que son ordre est defini par
 * l'utilisateur au lieu d'etre connu d'avance : les deux systemes se ramenent a
 * la meme abstraction, et les statistiques n'auront qu'un rang a consommer.
 *
 * L'ordre des ENUMERATIONS est persiste (colonne `grade_scale`) : ne jamais le
 * reordonner. Les etiquettes, elles, sont persistees telles quelles dans
 * `grade` — en ajouter est sans danger, en renommer une orphelinerait les blocs
 * existants.
 */
enum class GradeScale(
    val grades: List<String>,
    /** Nom de la couleur de circuit equivalente a chaque niveau de salle, dans l'ordre de [levels]. */
    private val colorNames: List<String> = emptyList(),
) {

    /** Echelle francaise, celle des salles et topos francophones. */
    FRENCH(
        grades = listOf(
            "3", "4", "5A", "5B", "5C",
            "6A", "6A+", "6B", "6B+", "6C", "6C+",
            "7A", "7A+", "7B", "7B+", "7C", "7C+",
            "8A", "8A+", "8B", "8B+", "8C", "8C+",
            "9A",
        ),
    ),

    /** Echelle V (Hueco), repandue dans le monde anglophone. */
    V_SCALE(
        grades = listOf(
            "V0", "V1", "V2", "V3", "V4", "V5", "V6", "V7", "V8",
            "V9", "V10", "V11", "V12", "V13", "V14", "V15", "V16", "V17",
        ),
    ),

    /**
     * Niveaux Climb Up, de 1 (le plus facile) a 9, qui remplacent les couleurs de la
     * salle depuis l'automne 2026. L'equivalence avec les anciennes couleurs vient des
     * grimpeurs, pas de l'enseigne : un ordre d'idee, qui garde l'historique comparable.
     *
     * Chaque niveau existe en trois ressentis, « 5−, 5, 5+ » : la salle annonce un 5, et
     * d'un 5 a l'autre l'ecart est grand. Le chiffre reste celui du mur (cf. [Feel]).
     *
     * « 3 » et « 4 » existent aussi en cotation francaise : une etiquette ne se lit
     * jamais sans son echelle (cf. [Bloc.gradeIn]).
     */
    CLIMB_UP(
        grades = (1..9).flatMap { level -> Feel.entries.map { "$level${it.suffix}" } },
        colorNames = listOf("Jaune", "Vert", "Bleu", "Bleu", "Violet", "Rouge", "Blanc", "Noir", "Noir"),
    ),
    ;

    /**
     * Rang de difficulte d'une etiquette, ou `null` si elle n'appartient pas a
     * cette echelle.
     *
     * Retourner `null` plutot que -1 ou 0 : un bloc cote dans une echelle puis
     * relu dans l'autre ne doit pas se retrouver silencieusement classe le plus
     * facile de la liste.
     */
    fun rankOf(grade: String): Int? = grades.indexOf(grade).takeIf { it >= 0 }

    /** true si une cotation dit aussi la couleur : une seule difficulte a saisir, pas deux. */
    val hasColors: Boolean get() = colorNames.isNotEmpty()

    /** Les cotations sans leur ressenti : ce que la salle affiche, et ce qu'on propose a la saisie. */
    val levels: List<String> = grades.map(::levelOf).distinct()

    /** « 5+ » -> « 5 ». Une cotation francaise reste entiere : le « + » de « 6A+ » n'est pas un ressenti. */
    fun levelOf(grade: String): String = if (hasColors) grade.takeWhile(Char::isDigit) else grade

    fun feelOf(grade: String): Feel =
        Feel.entries.firstOrNull { it.suffix == grade.removePrefix(levelOf(grade)) } ?: Feel.FAIR

    /**
     * Couleur equivalente a une cotation, cherchee par nom dans le circuit. Null si
     * l'echelle n'en a pas, ou si la salle n'a pas cette couleur.
     */
    fun colorOf(grade: String, circuit: List<CircuitColor>): CircuitColor? {
        val name = colorNames.getOrNull(levels.indexOf(levelOf(grade))) ?: return null
        return circuit.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }

    /** Niveaux reunis par couleur : une couleur, une pastille. Sans couleur, un niveau reste seul. */
    fun levelsByColor(circuit: List<CircuitColor>): List<Pair<CircuitColor?, List<String>>> =
        levels.groupBy { colorOf(it, circuit) ?: it }.map { (key, group) -> key as? CircuitColor to group }
}

/**
 * Ce qu'un bloc valait vraiment, face au niveau annonce par la salle.
 *
 * Relatif au niveau et non une seconde cotation : dire « dur pour un 5 » prend un appui,
 * choisir entre 5, 6 et 7 demande de trancher. Le suffixe fait partie de la cotation
 * enregistree : ne jamais le changer.
 */
enum class Feel(val suffix: String) {
    EASY("−"),
    FAIR(""),
    HARD("+"),
}
