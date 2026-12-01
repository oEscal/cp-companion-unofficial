package pt.cpcompanion.ui.feature.tickets

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import pt.cpcompanion.model.TicketDirection
import pt.cpcompanion.pdf.PdfTicketDraft

class PdfTicketReviewDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun nothingIsSavedUntilAllJourneysAreReviewedAndConfirmed() {
        var saved: List<PdfTicketDraft>? = null
        compose.setContent {
            MaterialTheme { ReviewHost(onConfirm = { saved = it }) }
        }
        compose.runOnIdle { assertNull(saved) }
        compose.onNodeWithTag("pdf-review-fields").performScrollToNode(hasTestTag("pdf-seat"))
        compose.onNodeWithTag("pdf-seat").performTextReplacement("109")
        compose.onNodeWithTag("pdf-review-confirm").performClick()
        compose.runOnIdle { assertNull(saved) }
        compose.onNodeWithTag("pdf-review-back").performClick()
        compose.onNodeWithTag("pdf-review-fields").performScrollToNode(hasTestTag("pdf-seat"))
        compose.onNodeWithTag("pdf-seat").assertTextContains("109")
        compose.onNodeWithTag("pdf-review-confirm").performClick()
        compose.onNodeWithTag("pdf-review-confirm").performClick()
        compose.runOnIdle {
            assertEquals(listOf("109", "33"), saved!!.map { it.seat })
        }
    }

    @Test
    fun cancellingOnReturnJourneyDiscardsBothJourneys() {
        var cancelled = false
        var saved: List<PdfTicketDraft>? = null
        compose.setContent {
            MaterialTheme { ReviewHost(onDismiss = { cancelled = true }, onConfirm = { saved = it }) }
        }
        compose.onNodeWithTag("pdf-review-confirm").performClick()
        compose.onNodeWithTag("pdf-review-cancel").performClick()
        compose.runOnIdle { assertTrue(cancelled); assertNull(saved) }
    }

    @Test
    fun invalidEditsDisableConfirmation() {
        compose.setContent {
            MaterialTheme { ReviewHost(initialDrafts = drafts().take(1)) }
        }
        compose.onNodeWithTag("pdf-review-fields").performScrollToNode(hasTestTag("pdf-departure"))
        compose.onNodeWithTag("pdf-departure").performTextReplacement("25:00")
        compose.onNodeWithTag("pdf-review-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("pdf-review-fields").performScrollToNode(hasTestTag("pdf-departure"))
        compose.onNodeWithTag("pdf-departure-error", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("pdf-departure").performTextReplacement("08:33")
        compose.onNodeWithTag("pdf-departure-error", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("pdf-review-confirm").assertIsEnabled()
    }

    @Test
    fun missingReferenceShowsErrorAtTheField() {
        compose.setContent {
            MaterialTheme { ReviewHost() }
        }
        compose.onNodeWithTag("pdf-review-fields").performScrollToNode(hasTestTag("pdf-reference"))
        compose.onNodeWithTag("pdf-reference").performTextReplacement("")
        compose.onNodeWithTag("pdf-review-fields").performScrollToNode(hasTestTag("pdf-reference"))
        compose.onNodeWithTag("pdf-reference-error", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("pdf-review-confirm").assertIsNotEnabled()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun ReviewHost(
        initialDrafts: List<PdfTicketDraft> = drafts(),
        onDismiss: () -> Unit = {},
        onConfirm: (List<PdfTicketDraft>) -> Unit = {},
    ) {
        var current by remember { mutableStateOf(initialDrafts) }
        var index by remember { mutableIntStateOf(0) }
        // Semantics tests edit text directly. Native IME/process recovery is checked separately.
        InterceptPlatformTextInput(interceptor = { _, _ -> awaitCancellation() }) {
            PdfTicketReviewDialog(current, index, { updated, page -> current = updated; index = page }, onDismiss, onConfirm)
        }
    }

    private fun drafts() = listOf(
        PdfTicketDraft("outbound", "3708-90000001", TicketDirection.OUTBOUND, "521", "Intercidades", "2026-11-19", "Coimbra-B", "Aveiro", "08:33", "09:02", "24", "108"),
        PdfTicketDraft("return", "3708-90000001", TicketDirection.RETURN, "620", "Intercidades", "2026-11-19", "Aveiro", "Coimbra-B", "18:27", "18:54", "24", "33"),
    )
}
