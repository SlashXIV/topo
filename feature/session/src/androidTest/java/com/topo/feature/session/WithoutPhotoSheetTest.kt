package com.topo.feature.session

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.topo.core.domain.model.AppSettings
import com.topo.core.domain.model.Bloc
import com.topo.core.domain.model.BlocLevel
import com.topo.core.domain.model.BlocStatus
import com.topo.core.domain.model.CircuitColor
import com.topo.core.domain.model.DifficultyDisplay
import com.topo.core.domain.model.GradeScale
import com.topo.core.ui.R as CoreR
import org.junit.Rule
import org.junit.Test

/** Le compteur suit l'echelle des reglages, et chaque appui porte le statut choisi. */
class WithoutPhotoSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources

    @Test
    fun each_tap_reports_its_level_and_the_chosen_status() {
        val added = mutableListOf<Pair<BlocLevel, BlocStatus>>()
        val five = BlocLevel.Grade("5", GradeScale.CLIMB_UP, "violet")
        composeRule.setContent {
            WithoutPhotoSheet(
                blocs = listOf(flashedAt(five)),
                settings = AppSettings(DifficultyDisplay.COLOR, GradeScale.CLIMB_UP),
                circuit = listOf(CircuitColor("violet", "Violet", 0, 0)),
                onAdd = { level, status -> added += level to status },
                onRemove = { _, _ -> },
                onDismiss = {},
            )
        }
        val label = resources.getString(CoreR.string.grade_climb_up_level, "5")
        val add = composeRule.onNodeWithContentDescription(resources.getString(R.string.session_without_photo_add, label))
        val remove = composeRule.onNodeWithContentDescription(resources.getString(R.string.session_without_photo_remove, label))

        remove.assertIsEnabled()
        add.performClick()
        composeRule.onNodeWithText(resources.getString(R.string.session_status_sent)).performClick()
        add.performClick()

        assertThat(added).containsExactly(five to BlocStatus.FLASHED, five to BlocStatus.SENT).inOrder()
        // Le bloc present est un flash : rien a retirer du cote « Reussi ».
        remove.assertIsNotEnabled()
    }

    /** Changer d'echelle laissait des blocs comptes que plus aucune ligne ne montrait. */
    @Test
    fun blocs_logged_in_another_scale_can_still_be_removed() {
        val french = BlocLevel.Grade("7C", GradeScale.FRENCH, null)
        val removed = mutableListOf<BlocLevel>()
        composeRule.setContent {
            WithoutPhotoSheet(
                blocs = listOf(flashedAt(french)),
                settings = AppSettings(DifficultyDisplay.COLOR, GradeScale.CLIMB_UP),
                circuit = emptyList(),
                onAdd = { _, _ -> },
                onRemove = { level, _ -> removed += level },
                onDismiss = {},
            )
        }

        composeRule.onNodeWithContentDescription(resources.getString(R.string.session_without_photo_remove, "7C"))
            .performScrollTo()
            .performClick()

        assertThat(removed).containsExactly(french)
    }

    private fun flashedAt(level: BlocLevel.Grade) = Bloc(
        id = "b1",
        sessionId = "s1",
        imagePath = null,
        imageWidth = 0,
        imageHeight = 0,
        grade = level.grade,
        gradeScale = level.scale,
        colorId = null,
        status = BlocStatus.FLASHED,
        attempts = 1,
        sentAt = 0L,
        feeling = null,
        createdAt = 0L,
    )
}
