package com.folderspan.pro.data.mapper

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.data.remote.dto.UserNotificationDto
import com.folderspan.pro.data.remote.dto.UserNotificationEnvelopeDto
import com.folderspan.pro.data.remote.dto.UserNotificationListDataDto
import com.folderspan.pro.domain.model.UserNotificationStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class UserNotificationMapperTest {
    @Test
    fun mapsUnknownTypeAndNormalizesEpochSeconds() {
        val notification = UserNotificationDto(
            id = " notice-1 ",
            userUuid = " user-1 ",
            title = " Title ",
            content = " Content ",
            locale = " zh-CN ",
            type = "future-event",
            status = "READ",
            link = " /support/reports/ticket-1 ",
            readAt = 1_700_000_001L,
            createdAt = 1_700_000_000L,
        ).toDomainOrNull()

        requireNotNull(notification)
        assertEquals("notice-1", notification.id)
        assertEquals("future-event", notification.type)
        assertEquals(UserNotificationStatus.Read, notification.status)
        assertEquals(1_700_000_001_000L, notification.readAtEpochMillis)
        assertEquals(1_700_000_000_000L, notification.createdAtEpochMillis)
        assertEquals("/support/reports/ticket-1", notification.link)
    }

    @Test
    fun keepsEpochMillisecondsAndDropsBlankIdentifiers() {
        val milliseconds = UserNotificationDto(
            id = "notice-2",
            createdAt = 1_700_000_000_123L,
        ).toDomainOrNull()

        assertEquals(1_700_000_000_123L, requireNotNull(milliseconds).createdAtEpochMillis)
        assertNull(UserNotificationDto(id = "   ").toDomainOrNull())
    }

    @Test
    fun pageMappingSkipsInvalidItemsAndPreservesBusinessFailures() {
        val success = UserNotificationEnvelopeDto(
            data = UserNotificationListDataDto(
                list = listOf(
                    UserNotificationDto(id = "valid", createdAt = 10),
                    UserNotificationDto(id = ""),
                ),
                total = 2,
                page = 2,
                pageSize = 30,
            ),
        ).toPageResult()

        val page = assertIs<ApiResult.Success<*>>(success).data as com.folderspan.pro.domain.model.UserNotificationPage
        assertEquals(listOf("valid"), page.items.map { it.id })
        assertEquals(2, page.total)
        assertEquals(2, page.page)

        val failure = UserNotificationEnvelopeDto<UserNotificationListDataDto>(
            code = 41001,
            msg = "not available",
        ).toPageResult()
        assertEquals(41001, assertIs<ApiResult.Failure>(failure).apiCode)
    }
}
