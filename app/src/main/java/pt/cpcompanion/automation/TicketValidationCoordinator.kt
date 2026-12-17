package pt.cpcompanion.automation

import android.content.Context
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.format.DateTimeParseException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import pt.cpcompanion.R
import pt.cpcompanion.TrainTrackerApplication
import pt.cpcompanion.domain.TripResolutionException
import pt.cpcompanion.model.Ticket
import pt.cpcompanion.model.TicketActivationMethod
import pt.cpcompanion.model.TicketAutomationState
import pt.cpcompanion.network.ApiConfigurationException
import pt.cpcompanion.network.ApiCooldownException
import pt.cpcompanion.network.ApiHttpException

object TicketValidationCoordinator {
    data class Outcome(
        val ticket: Ticket,
        val validated: Boolean,
        val shouldRetry: Boolean,
        val message: String,
    )

    suspend fun validateAndSchedule(context: Context, source: Ticket): Outcome {
        val app = context.applicationContext as TrainTrackerApplication
        val stores = app.container.stores
        fun superseded(): Outcome {
            val latest = stores.ticket(source.id)
            return Outcome(
                ticket = latest ?: source,
                validated = false,
                shouldRetry = latest?.automaticTrackingEnabled == true &&
                    latest.automationState == TicketAutomationState.NEEDS_VALIDATION,
                message = context.getString(R.string.ticket_changed_during_lookup),
            )
        }
        var expected = stores.ticket(source.id) ?: return superseded()
        return try {
            val result = TicketAutomationValidator.validate(context, expected)
            val validated = stores.replaceTicketIfUnchanged(expected, result) ?: return superseded()
            expected = validated
            TicketActivationScheduler.schedule(context, validated, force = true)
            Outcome(
                ticket = validated,
                validated = true,
                shouldRetry = false,
                message = "Ticket validated; automatic tracking is scheduled",
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val classification = classify(error)
            val failures = expected.validationFailureCount + 1
            val exhausted = classification.maxAttempts?.let { failures >= it } == true
            val permanent = !classification.transient || exhausted
            val message = when {
                !classification.transient -> classification.message
                exhausted -> "Validation failed repeatedly: ${classification.message}"
                else -> "Validation will retry automatically: ${classification.message}"
            }
            val updated = stores.replaceTicketIfUnchanged(
                expected,
                expected.copy(
                    automaticTrackingEnabled = if (permanent) false else expected.automaticTrackingEnabled,
                    automationState = if (permanent) TicketAutomationState.FAILED else TicketAutomationState.NEEDS_VALIDATION,
                    activationEpochMillis = if (permanent) null else expected.activationEpochMillis,
                    activationMethod = if (permanent) TicketActivationMethod.NONE else expected.activationMethod,
                    schedulingFingerprint = if (permanent) null else expected.schedulingFingerprint,
                    automationMessage = if (permanent) "$message. Re-enable automatic tracking after correcting the ticket." else message,
                    lastAutomationAttemptEpochMillis = System.currentTimeMillis(),
                    validationFailureCount = failures,
                ),
            ) ?: return superseded()
            if (permanent) TicketActivationScheduler.cancel(context, expected.id)
            Outcome(updated, validated = false, shouldRetry = !permanent, message = message)
        }
    }

    private fun classify(error: Throwable): FailureClassification = when (error) {
        is ApiCooldownException -> FailureClassification(true, "CP is rate limiting requests")
        is ApiHttpException -> when {
            error.statusCode == 429 -> FailureClassification(true, "CP is rate limiting requests")
            error.statusCode in setOf(401, 403) -> FailureClassification(true, "CP authorization is temporarily unavailable")
            error.statusCode == 404 -> FailureClassification(false, "CP could not find this train on the selected service date")
            error.statusCode in 400..499 -> FailureClassification(false, "The ticket is not accepted by the CP trip service")
            else -> FailureClassification(true, "CP is temporarily unavailable")
        }
        is TripResolutionException -> FailureClassification(false, error.message ?: "Ticket stations do not match the train trip")
        is DateTimeParseException -> FailureClassification(false, "The ticket service date is invalid")
        is ApiConfigurationException -> FailureClassification(true, error.message ?: "CP configuration is unavailable")
        is SocketTimeoutException -> FailureClassification(true, "CP validation timed out")
        is UnknownHostException -> FailureClassification(true, "Network unavailable")
        is SerializationException -> FailureClassification(
            transient = true,
            message = "CP returned an unreadable response",
            maxAttempts = MAX_TRANSIENT_VALIDATION_FAILURES,
        )
        is IOException -> FailureClassification(true, error.message ?: "Network unavailable")
        is IllegalArgumentException -> FailureClassification(false, error.message ?: "Invalid ticket data")
        else -> FailureClassification(
            transient = true,
            message = error.message ?: error.javaClass.simpleName,
            maxAttempts = MAX_TRANSIENT_VALIDATION_FAILURES,
        )
    }

    private data class FailureClassification(
        val transient: Boolean,
        val message: String,
        val maxAttempts: Int? = null,
    )

    private const val MAX_TRANSIENT_VALIDATION_FAILURES = 6
}
