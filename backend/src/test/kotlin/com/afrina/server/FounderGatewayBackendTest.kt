package com.afrina.server

import com.afrina.server.config.ServerConfig
import com.afrina.server.models.BootstrapOwnerRequest
import com.afrina.server.models.LoginRequest
import com.afrina.server.models.RefreshTokenRequest
import com.afrina.server.models.RegisterRequest
import com.afrina.server.store.ExecutionLevel
import com.afrina.server.store.GatewayBackendStore
import com.afrina.server.store.GatewayEvaluationRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FounderGatewayBackendTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `founder bootstrap login token lifecycle level3 gate and revocation enforce security`() = testApplication {
        var fakeClockMs = 1_700_000_000_000L
        val config = ServerConfig(
            accessTokenTtlSeconds = 120L,
            refreshTokenTtlSeconds = 3600L,
        )
        val store = GatewayBackendStore(config = config, clockEpochMs = { fakeClockMs })
        application {
            afrinaModule(config = config, store = store)
        }

        // 1. Health check shows awaiting bootstrap honestly
        val healthRes = client.get("/v1/system/health")
        assertEquals(HttpStatusCode.OK, healthRes.status)
        assertTrue(healthRes.bodyAsText().contains("AWAITING_FOUNDER_BOOTSTRAP"))

        // 2. Bootstrap founder once
        val bootstrapRes = client.post("/v1/auth/bootstrap-owner") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"founder@afrina.dev","displayName":"Founder","password":"StrongFounderPassword!123"}""")
        }
        assertEquals(HttpStatusCode.Created, bootstrapRes.status)

        // Second bootstrap attempt is rejected
        val secondBootstrap = client.post("/v1/auth/bootstrap-owner") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"attacker@afrina.dev","displayName":"Attacker","password":"AttackerPassword!123"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, secondBootstrap.status)

        // 3. Login as Founder
        val loginRes = client.post("/v1/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"founder@afrina.dev","password":"StrongFounderPassword!123"}""")
        }
        assertEquals(HttpStatusCode.OK, loginRes.status)
        val loginJson = json.parseToJsonElement(loginRes.bodyAsText()).jsonObject["data"]!!.jsonObject
        val ownerAccessToken = loginJson["accessToken"]!!.jsonPrimitive.content
        val ownerRefreshToken = loginJson["refreshToken"]!!.jsonPrimitive.content

        // 4. Register standard USER and verify standard USER cannot execute Level 2/3 actions
        val regRes = client.post("/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"guest@afrina.dev","displayName":"Guest","password":"GuestPassword!123"}""")
        }
        assertEquals(HttpStatusCode.Created, regRes.status)
        val guestLoginRes = client.post("/v1/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"guest@afrina.dev","password":"GuestPassword!123"}""")
        }
        val guestToken = json.parseToJsonElement(guestLoginRes.bodyAsText()).jsonObject["data"]!!
            .jsonObject["accessToken"]!!.jsonPrimitive.content

        val guestLevel3Attempt = client.post("/v1/gateway/evaluate") {
            header(HttpHeaders.Authorization, "Bearer $guestToken")
            contentType(ContentType.Application.Json)
            setBody("""{"actionName":"github.merge_main","targetResource":"main","level":"LEVEL_3_FOUNDER_APPROVAL","requiredScope":"github:merge_release"}""")
        }
        assertEquals(HttpStatusCode.OK, guestLevel3Attempt.status)
        val guestDecision = json.parseToJsonElement(guestLevel3Attempt.bodyAsText()).jsonObject["data"]!!
            .jsonObject["decision"]!!.jsonPrimitive.content
        assertEquals("DENIED", guestDecision)

        // 5. Founder Level 3 triggers AWAITING_FOUNDER_APPROVAL -> Approve -> Single-use execution ALLOWED
        val level3ProposalRes = client.post("/v1/gateway/evaluate") {
            header(HttpHeaders.Authorization, "Bearer $ownerAccessToken")
            contentType(ContentType.Application.Json)
            setBody("""{"actionName":"github.merge_main","targetResource":"main","level":"LEVEL_3_FOUNDER_APPROVAL","requiredScope":"github:merge_release","payloadSummary":"Promote v1.1"}""")
        }
        val level3Data = json.parseToJsonElement(level3ProposalRes.bodyAsText()).jsonObject["data"]!!.jsonObject
        assertEquals("AWAITING_FOUNDER_APPROVAL", level3Data["decision"]!!.jsonPrimitive.content)
        val approvalId = level3Data["approvalId"]!!.jsonPrimitive.content

        val approveRes = client.post("/v1/gateway/approvals/$approvalId") {
            header(HttpHeaders.Authorization, "Bearer $ownerAccessToken")
            contentType(ContentType.Application.Json)
            setBody("""{"approved":true,"reason":"Verified by founder"}""")
        }
        assertEquals(HttpStatusCode.OK, approveRes.status)

        val executeApprovedRes = client.post("/v1/gateway/evaluate") {
            header(HttpHeaders.Authorization, "Bearer $ownerAccessToken")
            contentType(ContentType.Application.Json)
            setBody("""{"actionName":"github.merge_main","targetResource":"main","level":"LEVEL_3_FOUNDER_APPROVAL","requiredScope":"github:merge_release","approvalId":"$approvalId"}""")
        }
        val execDecision = json.parseToJsonElement(executeApprovedRes.bodyAsText()).jsonObject["data"]!!
            .jsonObject["decision"]!!.jsonPrimitive.content
        assertEquals("ALLOWED", execDecision)

        // Single-use replay of same approvalId must fail
        val replayRes = client.post("/v1/gateway/evaluate") {
            header(HttpHeaders.Authorization, "Bearer $ownerAccessToken")
            contentType(ContentType.Application.Json)
            setBody("""{"actionName":"github.merge_main","targetResource":"main","level":"LEVEL_3_FOUNDER_APPROVAL","requiredScope":"github:merge_release","approvalId":"$approvalId"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, replayRes.status)

        // 6. Token expiration check
        fakeClockMs += 130_000L
        val expiredRes = client.get("/v1/gateway/capabilities") {
            header(HttpHeaders.Authorization, "Bearer $ownerAccessToken")
        }
        assertEquals(HttpStatusCode.Unauthorized, expiredRes.status)

        // 7. Refresh issues new token and logout revokes it
        val refreshRes = client.post("/v1/auth/refresh") {
            contentType(ContentType.Application.Json)
            setBody("""{"refreshToken":"$ownerRefreshToken"}""")
        }
        assertEquals(HttpStatusCode.OK, refreshRes.status)
        val refreshedToken = json.parseToJsonElement(refreshRes.bodyAsText()).jsonObject["data"]!!
            .jsonObject["accessToken"]!!.jsonPrimitive.content

        val logoutRes = client.post("/v1/auth/logout") {
            header(HttpHeaders.Authorization, "Bearer $refreshedToken")
            contentType(ContentType.Application.Json)
            setBody("""{}""")
        }
        assertEquals(HttpStatusCode.OK, logoutRes.status)

        val afterRevokeRes = client.get("/v1/gateway/capabilities") {
            header(HttpHeaders.Authorization, "Bearer $refreshedToken")
        }
        assertEquals(HttpStatusCode.Unauthorized, afterRevokeRes.status)

        // Ensure capability matrix honestly reports missing external secrets
        val newLoginRes = client.post("/v1/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"founder@afrina.dev","password":"StrongFounderPassword!123"}""")
        }
        val newToken = json.parseToJsonElement(newLoginRes.bodyAsText()).jsonObject["data"]!!
            .jsonObject["accessToken"]!!.jsonPrimitive.content
        val capRes = client.get("/v1/gateway/capabilities") {
            header(HttpHeaders.Authorization, "Bearer $newToken")
        }
        assertEquals(HttpStatusCode.OK, capRes.status)
        val capBody = capRes.bodyAsText()
        assertFalse(capBody.contains("error"))
    }
}
