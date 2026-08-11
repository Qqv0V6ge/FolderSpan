package com.folderspan.pro.presentation.screen.feedback

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.domain.model.FeedbackAttachment
import com.folderspan.pro.domain.model.FeedbackDownload
import com.folderspan.pro.domain.model.FeedbackPage
import com.folderspan.pro.domain.usecase.FeedbackSessionService
import com.folderspan.pro.testing.FakeFeedbackRepository
import com.folderspan.pro.testing.FakeUserRepository
import com.folderspan.pro.testing.feedbackCase
import com.folderspan.pro.testing.feedbackSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlinx.datetime.TimeZone
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FeedbackViewModelTest {
    @get:Rule
    val mainDispatcherRule = FeedbackMainDispatcherRule()

    @AfterTest
    fun tearDown() {
        SessionManager.clear()
    }

    @Test
    fun formValidatesContentAndPreventsDuplicateSubmissionWhilePreservingFailureInput() = runTest {
        val repository = FakeFeedbackRepository()
        val gate = CompletableDeferred<Unit>()
        repository.submitHandler = { _, _ -> gate.await(); ApiResult.Failure("try later") }
        val viewModel = FeedbackFormViewModel(
            repository = repository,
            sessionService = FeedbackSessionService(repository, FakeUserRepository(), sessionProvider = { null }),
            onUnauthorized = {},
            metadata = FeedbackClientMetadata("2.0.0", "linux"),
        )

        viewModel.submit()
        assertNotNull(viewModel.state.value.contentErrorMessage)
        viewModel.onContentChange("important details")
        viewModel.submit()
        viewModel.submit()
        runCurrent()

        assertEquals(1, repository.submittedDrafts.size)
        assertEquals("2.0.0", repository.submittedDrafts.single().appVersion)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("important details", viewModel.state.value.content)
        assertEquals("try later", viewModel.state.value.formErrorMessage)
        assertFalse(viewModel.state.value.isSubmitting)
    }

    @Test
    fun listDeduplicatesPagesAndRetainsStaleDataWhenRefreshFails() = runTest {
        val repository = FakeFeedbackRepository()
        var call = 0
        repository.listHandler = { query, _ ->
            call++
            when (call) {
                1 -> ApiResult.Success(FeedbackPage(listOf(feedbackSummary("one"), feedbackSummary("two")), 3))
                2 -> ApiResult.Success(FeedbackPage(listOf(feedbackSummary("two"), feedbackSummary("three")), 3))
                else -> ApiResult.Failure("offline")
            }
        }
        val viewModel = FeedbackTicketListViewModel(
            FeedbackSessionService(repository, FakeUserRepository(), sessionProvider = { null }),
            onUnauthorized = {},
        )
        viewModel.onSessionChanged(AuthSession("token"))

        viewModel.load(refresh = true)
        advanceUntilIdle()
        viewModel.load(refresh = false)
        advanceUntilIdle()

        assertEquals(listOf("one", "two", "three"), viewModel.state.value.items.map { it.uuid })
        assertFalse(viewModel.state.value.hasMore)

        viewModel.load(refresh = true)
        advanceUntilIdle()
        assertEquals(listOf("one", "two", "three"), viewModel.state.value.items.map { it.uuid })
        assertEquals("offline", viewModel.state.value.refreshMessage)
    }

    @Test
    fun detailRefreshesAfterWorkflowAndRetainsLastServerStateOnRefreshFailure() = runTest {
        val repository = FakeFeedbackRepository()
        var detailCall = 0
        repository.detailHandler = { uuid, _ ->
            detailCall++
            when (detailCall) {
                1 -> ApiResult.Success(feedbackCase(uuid))
                2 -> ApiResult.Success(feedbackCase(uuid).copy(feedback = feedbackSummary(uuid, status = "waiting_user")))
                else -> ApiResult.Failure("refresh failed")
            }
        }
        val viewModel = FeedbackTicketDetailViewModel(
            uuid = "ticket",
            sessionService = FeedbackSessionService(repository, FakeUserRepository(), sessionProvider = { null }),
            onUnauthorized = {},
        )
        viewModel.onSessionChanged(AuthSession("token"))
        viewModel.load()
        advanceUntilIdle()

        viewModel.onSupplementContentChange("more context")
        viewModel.supplement()
        advanceUntilIdle()

        assertEquals("waiting_user", viewModel.state.value.ticket?.feedback?.status)
        assertEquals("", viewModel.state.value.supplementContent)

        viewModel.load(force = true)
        advanceUntilIdle()
        assertEquals("waiting_user", viewModel.state.value.ticket?.feedback?.status)
        assertEquals("refresh failed", viewModel.state.value.refreshMessage)
    }

    @Test
    fun cancelStopsInFlightDetailOperationAndRestoresIdleState() = runTest {
        val repository = FakeFeedbackRepository().apply {
            detailHandler = { uuid, _ -> ApiResult.Success(feedbackCase(uuid)) }
        }
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        repository.supplementHandler = { _, _, _ ->
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        val viewModel = FeedbackTicketDetailViewModel(
            uuid = "ticket",
            sessionService = FeedbackSessionService(repository, FakeUserRepository(), sessionProvider = { null }),
            onUnauthorized = {},
        )
        viewModel.onSessionChanged(AuthSession("token"))
        viewModel.load()
        advanceUntilIdle()
        viewModel.onSupplementContentChange("more context")

        viewModel.supplement()
        runCurrent()
        started.await()
        assertEquals(FeedbackDetailOperation.Supplement, viewModel.state.value.operation)
        viewModel.cancelOperation()
        runCurrent()

        assertTrue(cancelled.isCompleted)
        assertEquals(null, viewModel.state.value.operation)
        assertEquals("more context", viewModel.state.value.supplementContent)
    }

    @Test
    fun downloadFallsBackToSanitizedAttachmentMetadataName() = runTest {
        val repository = FakeFeedbackRepository().apply {
            downloadHandler = { _, _, _ ->
                ApiResult.Success(FeedbackDownload(fileName = null, contentType = "text/plain", bytes = byteArrayOf(1)))
            }
        }
        val viewModel = FeedbackTicketDetailViewModel(
            uuid = "ticket",
            sessionService = FeedbackSessionService(repository, FakeUserRepository(), sessionProvider = { null }),
            onUnauthorized = {},
        )
        viewModel.onSessionChanged(AuthSession("token"))
        val effect = backgroundScope.async { viewModel.effect.first() }
        runCurrent()

        viewModel.download("attachment", "../diagnostic.log")
        advanceUntilIdle()

        val saved = assertIs<FeedbackDetailEffect.SaveDownload>(effect.await()).file
        assertEquals("diagnostic.log", saved.fileName)
    }

    @Test
    fun deleteAttachmentPassesIdentifiersAndRefreshesAttachmentList() = runTest {
        val attachment = FeedbackAttachment(
            uuid = "attachment",
            originalName = "diagnostic.log",
            contentType = "text/plain",
            size = 3,
            createdAt = "now",
        )
        var detailCall = 0
        var deletedArguments: Triple<String, String, String>? = null
        val repository = FakeFeedbackRepository().apply {
            detailHandler = { uuid, _ ->
                detailCall++
                ApiResult.Success(
                    feedbackCase(uuid).copy(
                        attachments = if (detailCall == 1) listOf(attachment) else emptyList(),
                    ),
                )
            }
            deleteAttachmentHandler = { uuid, attachmentUuid, token ->
                deletedArguments = Triple(uuid, attachmentUuid, token)
                ApiResult.Success(true)
            }
        }
        val viewModel = FeedbackTicketDetailViewModel(
            uuid = "ticket",
            sessionService = FeedbackSessionService(repository, FakeUserRepository(), sessionProvider = { null }),
            onUnauthorized = {},
        )
        viewModel.onSessionChanged(AuthSession("token"))
        viewModel.load()
        advanceUntilIdle()

        viewModel.deleteAttachment("attachment")
        advanceUntilIdle()

        assertEquals(Triple("ticket", "attachment", "token"), deletedArguments)
        assertTrue(viewModel.state.value.ticket?.attachments.orEmpty().isEmpty())
    }

    @Test
    fun unknownServerValuesRemainReadableAndBounded() {
        assertEquals("future state", feedbackStatusLabel("future_state"))
        assertEquals("custom", feedbackPriorityLabel("custom"))
        assertEquals(strings.AppStrings.ui_feedback, feedbackTypeLabel("feedback"))
        assertEquals(strings.AppStrings.ui_feedback_event_status_changed, feedbackEventLabel("status_changed"))
        assertTrue(safeFeedbackServerLabel("x".repeat(200)).length <= 80)
    }

    @Test
    fun feedbackTimestampsUseReadableLocalDateTimeFormat() {
        val shanghai = TimeZone.of("Asia/Shanghai")

        assertEquals(
            "2026-08-11 01:01:52",
            formatFeedbackDateTime("2026-08-10T17:01:52Z", shanghai),
        )
        assertEquals("server-time", formatFeedbackDateTime("server-time", shanghai))
        assertEquals(strings.AppStrings.ui_unknown, formatFeedbackDateTime("", shanghai))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class FeedbackMainDispatcherRule(
    private val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}
