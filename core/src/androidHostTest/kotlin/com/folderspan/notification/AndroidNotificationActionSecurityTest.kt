package com.folderspan.notification

import com.folderspan.security.SecurityTokenSource
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidNotificationActionSecurityTest {
    @Test
    fun spoofedIntentEnvelopeIsRejectedAndValidUserActionIsSingleUse() {
        val authorizer = NotificationActionAuthorizer(
            nowMs = { 1_000L },
            requestIdSource = SecurityTokenSource { "request-id-0000000000000001" },
            tokenSource = SecurityTokenSource { "valid-action-token-0000000000000001" },
        )
        val payload = mapOf("request_kind" to "DeviceConnection", "owner" to "device-a")
        val credential = authorizer.issue(
            notificationId = 41,
            actionId = NotificationActionKeys.ACTION_APPROVE,
            payload = payload,
            lifetimeMs = 60_000,
        )

        assertFalse(
            authorizer.consume(
                credential.requestId,
                "forged-action-token-00000000000000",
                41,
                NotificationActionKeys.ACTION_APPROVE,
                payload,
            ),
        )
        assertFalse(
            authorizer.consume(
                credential.requestId,
                credential.token,
                42,
                NotificationActionKeys.ACTION_APPROVE,
                payload,
            ),
        )
        assertFalse(
            authorizer.consume(
                credential.requestId,
                credential.token,
                41,
                NotificationActionKeys.ACTION_REJECT,
                payload,
            ),
        )
        assertFalse(
            authorizer.consume(
                credential.requestId,
                credential.token,
                41,
                NotificationActionKeys.ACTION_APPROVE,
                payload + ("owner" to "attacker"),
            ),
        )
        assertTrue(
            authorizer.consume(
                credential.requestId,
                credential.token,
                41,
                NotificationActionKeys.ACTION_APPROVE,
                payload,
            ),
        )
        assertFalse(
            authorizer.consume(
                credential.requestId,
                credential.token,
                41,
                NotificationActionKeys.ACTION_APPROVE,
                payload,
            ),
        )
    }

    @Test
    fun expiredIntentEnvelopeCannotTriggerNotificationAction() {
        var now = 10L
        val authorizer = NotificationActionAuthorizer(
            nowMs = { now },
            requestIdSource = SecurityTokenSource { "request-id-0000000000000002" },
            tokenSource = SecurityTokenSource { "valid-action-token-0000000000000002" },
        )
        val credential = authorizer.issue(
            notificationId = 42,
            actionId = NotificationActionKeys.ACTION_REJECT,
            payload = emptyMap(),
            lifetimeMs = 5,
        )
        now = 15L

        assertFalse(
            authorizer.consume(
                credential.requestId,
                credential.token,
                42,
                NotificationActionKeys.ACTION_REJECT,
                emptyMap(),
            ),
        )
    }
}
