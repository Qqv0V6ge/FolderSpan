package com.folderspan.pro.di

import com.folderspan.notification.LocalNotifier
import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.core.network.httpClient
import com.folderspan.pro.data.remote.api.UserApiService
import com.folderspan.pro.data.remote.api.UserNotificationApiService
import com.folderspan.pro.data.repository.DefaultUserNotificationRepository
import com.folderspan.pro.data.repository.DefaultUserRepository
import com.folderspan.pro.domain.model.AccountNotification
import com.folderspan.pro.domain.model.AccountNotificationPayloadKeys
import com.folderspan.pro.domain.model.UserNotificationQuery
import com.folderspan.pro.domain.model.UserNotificationSnapshot
import com.folderspan.pro.domain.model.UserNotificationStatus
import com.folderspan.pro.domain.usecase.UserNotificationSessionService
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.absoluteValue
import kotlin.random.Random

class UserNotificationRuntime(
    private val client: HttpClient = httpClient(),
    private val sessionService: UserNotificationSessionService = defaultSessionService(client),
) {
    private val mutableState = MutableStateFlow(UserNotificationSnapshot())
    val state: StateFlow<UserNotificationSnapshot> = mutableState.asStateFlow()

    private val foreground = MutableStateFlow(false)
    private val loadMutex = Mutex()
    private val recentEventIds = LinkedHashSet<String>()
    private var controlJob: Job? = null
    private var runtimeScope: CoroutineScope? = null
    private var activeUserKey: String? = null
    private var currentPage = 0

    fun start(scope: CoroutineScope) {
        if (controlJob != null) return
        runtimeScope = scope
        controlJob = scope.launch {
            combine(SessionManager.session, foreground) { session, isForeground -> session to isForeground }
                .collectLatest { (session, isForeground) ->
                    if (session == null) {
                        activeUserKey = null
                        currentPage = 0
                        recentEventIds.clear()
                        mutableState.value = UserNotificationSnapshot()
                        return@collectLatest
                    }

                    val userKey = session.userUuid ?: session.userEmail ?: session.accessToken
                    if (activeUserKey != userKey) {
                        activeUserKey = userKey
                        currentPage = 0
                        recentEventIds.clear()
                        mutableState.value = UserNotificationSnapshot()
                    }
                    if (!isForeground) {
                        mutableState.update { it.copy(isStreaming = false) }
                        return@collectLatest
                    }

                    refresh(reset = currentPage == 0)
                    streamUntilCancelled()
                }
        }
    }

    fun enterForeground() {
        foreground.value = true
    }

    fun enterBackground() {
        foreground.value = false
    }

    fun setStatusFilter(status: UserNotificationStatus?) {
        if (mutableState.value.statusFilter == status) return
        currentPage = 0
        mutableState.update { it.copy(statusFilter = status, items = emptyList(), hasMore = false) }
        runtimeScope?.launch { refresh(reset = true) }
    }

    suspend fun refresh(reset: Boolean = true) {
        if (SessionManager.currentSession() == null) return
        loadMutex.withLock {
            mutableState.update { it.copy(isRefreshing = true, errorMessage = null) }
            val status = mutableState.value.statusFilter
            val (pageResult, unreadResult) = coroutineScope {
                val page = async { sessionService.list(UserNotificationQuery(status = status)) }
                val unread = async {
                    sessionService.list(
                        UserNotificationQuery(status = UserNotificationStatus.Unread, pageSize = 1),
                    )
                }
                page.await() to unread.await()
            }
            when (pageResult) {
                is ApiResult.Success -> {
                    val page = pageResult.data
                    currentPage = page.page
                    val items = if (reset) {
                        page.items
                    } else {
                        (page.items + mutableState.value.items).distinctBy(AccountNotification::id)
                    }
                    mutableState.update { current ->
                        current.copy(
                            items = items.sortedByDescending(AccountNotification::createdAtEpochMillis),
                            isRefreshing = false,
                            hasMore = items.size < page.total,
                            errorMessage = null,
                        )
                    }
                }

                is ApiResult.Failure -> mutableState.update {
                    it.copy(isRefreshing = false, errorMessage = pageResult.message)
                }
            }
            if (unreadResult is ApiResult.Success) {
                mutableState.update { it.copy(unreadTotal = unreadResult.data.total) }
            }
        }
    }

    suspend fun loadMore() {
        if (SessionManager.currentSession() == null) return
        val snapshot = mutableState.value
        if (!snapshot.hasMore || snapshot.isLoadingMore || snapshot.isRefreshing) return
        loadMutex.withLock {
            mutableState.update { it.copy(isLoadingMore = true, errorMessage = null) }
            val nextPage = currentPage + 1
            when (
                val result = sessionService.list(
                    UserNotificationQuery(
                        status = mutableState.value.statusFilter,
                        page = nextPage,
                    ),
                )
            ) {
                is ApiResult.Success -> {
                    currentPage = result.data.page
                    val merged = (mutableState.value.items + result.data.items)
                        .distinctBy(AccountNotification::id)
                        .sortedByDescending(AccountNotification::createdAtEpochMillis)
                    mutableState.update {
                        it.copy(
                            items = merged,
                            isLoadingMore = false,
                            hasMore = merged.size < result.data.total,
                        )
                    }
                }

                is ApiResult.Failure -> mutableState.update {
                    it.copy(isLoadingMore = false, errorMessage = result.message)
                }
            }
        }
    }

    suspend fun markRead(ids: Collection<String>): Boolean {
        val normalized = ids.map(String::trim).filter(String::isNotEmpty).distinct()
        if (normalized.isEmpty()) return true
        val idSet = normalized.toSet()
        mutableState.update { current ->
            current.copy(
                items = current.items.map { item ->
                    if (item.id in idSet) item.copy(status = UserNotificationStatus.Read) else item
                },
                unreadTotal = (current.unreadTotal - current.items.count {
                    it.id in idSet && it.status == UserNotificationStatus.Unread
                }).coerceAtLeast(0),
            )
        }
        val result = if (normalized.size == 1) {
            sessionService.markRead(normalized.first())
        } else {
            sessionService.batchMarkRead(normalized)
        }
        if (result is ApiResult.Failure) {
            mutableState.update { it.copy(errorMessage = result.message) }
            refresh(reset = true)
            return false
        }
        if (mutableState.value.statusFilter == UserNotificationStatus.Unread) {
            mutableState.update { it.copy(items = it.items.filterNot { item -> item.id in idSet }) }
        }
        return true
    }

    suspend fun markAllLoadedRead(): Boolean =
        markRead(state.value.items.filter { it.status == UserNotificationStatus.Unread }.map(AccountNotification::id))

    fun consumeBanner(id: String) {
        mutableState.update { current ->
            if (current.banner?.id == id) current.copy(banner = null) else current
        }
    }

    suspend fun stop() {
        cancel()
        client.close()
    }

    fun cancel() {
        controlJob?.cancel()
        controlJob = null
        runtimeScope = null
        foreground.value = false
        mutableState.update { it.copy(isStreaming = false) }
    }

    private suspend fun streamUntilCancelled() {
        var backoffMillis = 1_000L
        while (foreground.value && SessionManager.currentSession() != null) {
            mutableState.update { it.copy(isStreaming = true) }
            val result = try {
                sessionService.stream(::handleStreamMessage)
            } catch (cancellation: CancellationException) {
                throw cancellation
            }
            mutableState.update { it.copy(isStreaming = false) }
            if (!foreground.value || SessionManager.currentSession() == null) return
            if (result is ApiResult.Failure) {
                mutableState.update { it.copy(errorMessage = result.message) }
            }
            val jitter = (backoffMillis * 0.2).toLong()
            delay(backoffMillis + Random.nextLong(-jitter, jitter + 1))
            backoffMillis = (backoffMillis * 2).coerceAtMost(30_000L)
        }
    }

    private suspend fun handleStreamMessage(notification: AccountNotification) {
        if (!rememberEvent(notification.id)) return
        mutableState.update { it.copy(banner = notification, errorMessage = null) }
        LocalNotifier.notify(
            id = accountSystemNotificationId(notification.id),
            title = notification.title.ifBlank { "FolderSpan" },
            body = notification.content,
            payloadData = buildMap {
                put(AccountNotificationPayloadKeys.Source, AccountNotificationPayloadKeys.SourceAccount)
                put(AccountNotificationPayloadKeys.Id, notification.id)
                notification.link?.let { put(AccountNotificationPayloadKeys.Link, it) }
            },
        )
        refresh(reset = false)
    }

    private fun rememberEvent(id: String): Boolean {
        if (!recentEventIds.add(id)) return false
        while (recentEventIds.size > 256) {
            recentEventIds.remove(recentEventIds.first())
        }
        return true
    }
}

private fun defaultSessionService(client: HttpClient): UserNotificationSessionService {
    val repository = DefaultUserNotificationRepository(UserNotificationApiService(client))
    val userRepository = DefaultUserRepository(UserApiService(client))
    return UserNotificationSessionService(repository, userRepository)
}

private fun accountSystemNotificationId(id: String): Int =
    0x40000000 or (id.hashCode().absoluteValue and 0x3fffffff)
