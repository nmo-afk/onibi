package tv.onibi.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktResponseTest {
    @Test
    fun onlyAnOrdinaryPendingResponseWaitsForDeviceApproval() {
        assertTrue(checkTraktResponse(OnibiHttp.Response(200, "{}"), TraktOperation.POLL_CODE))
        assertFalse(checkTraktResponse(OnibiHttp.Response(400, ""), TraktOperation.POLL_CODE))
        for ((code, reason) in mapOf(404 to "invalid", 409 to "already used", 410 to "expired", 418 to "declined")) {
            assertTrue(message(OnibiHttp.Response(code, ""), TraktOperation.POLL_CODE).contains(reason))
        }
        assertTrue(message(OnibiHttp.Response(429, "", retryAfterSeconds = 25), TraktOperation.POLL_CODE)
            .contains("Try again in 25 seconds"))
    }

    @Test
    fun networkResponsesDoNotMasqueradeAsRegistrationOrCredentialErrors() {
        val challenge = OnibiHttp.Response(403, "<html>private fixture payload</html>", cloudflareChallenge = true)
        val cloudflare = message(challenge, TraktOperation.REQUEST_CODE)
        assertTrue(cloudflare.contains("Cloudflare"))
        assertFalse(cloudflare.contains("private fixture payload"))
        assertTrue(message(
            OnibiHttp.Response(503, "<html>Sorry, you have been blocked. Cloudflare Ray ID.</html>"),
            TraktOperation.REFRESH
        ).contains("Cloudflare"))
        assertTrue(message(OnibiHttp.Response(403, "{}"), TraktOperation.REQUEST_CODE).contains("app approval"))
        val unknownGateway = message(
            OnibiHttp.Response(403, "<html>CAPTCHA challenge</html>"), TraktOperation.REQUEST_CODE
        )
        assertTrue(unknownGateway.contains("network"))
        assertFalse(unknownGateway.contains("Cloudflare"))
        assertTrue(message(OnibiHttp.Response(503, "{}"), TraktOperation.REFRESH).contains("temporarily unavailable"))
        assertTrue(message(OnibiHttp.Response(401, "{}"), TraktOperation.REQUEST_CODE).contains("client ID"))
        assertTrue(message(OnibiHttp.Response(400, "<html>Unknown proxy</html>"), TraktOperation.POLL_CODE)
            .contains("unexpected web page"))
    }

    private fun message(response: OnibiHttp.Response, operation: TraktOperation): String =
        assertThrows(ServiceError::class.java) { checkTraktResponse(response, operation) }.message.orEmpty()
}
