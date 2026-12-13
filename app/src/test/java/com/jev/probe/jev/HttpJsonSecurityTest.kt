package com.jev.probe.jev

import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HttpJsonSecurityTest {

    @Test
    fun rejectsCleartextHttpEndpoint() {
        try {
            HttpJson.post(
                url = "http://101.132.131.220:11111/v1/chat/completions",
                key = "dummy",
                body = JSONObject(),
                route = Route.REPLY
            )
            fail("Expected ApiException for cleartext HTTP URL")
        } catch (e: ApiException) {
            assertTrue(e.message.orEmpty().contains("HTTPS"))
        }
    }
}
