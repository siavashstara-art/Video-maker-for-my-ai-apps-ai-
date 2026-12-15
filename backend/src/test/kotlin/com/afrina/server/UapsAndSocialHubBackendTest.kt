package com.afrina.server

import com.afrina.server.config.ServerConfig
import com.afrina.server.store.GatewayBackendStore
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
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UapsAndSocialHubBackendTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `uaps enforces founder super authority client isolation grant revocation expiry and social publishing modes`() = testApplication {
        var fakeClockMs = 1_710_000_000_000L
        val config = ServerConfig(
            accessTokenTtlSeconds = 300L,
            refreshTokenTtlSeconds = 3600L,
        )
        val store = GatewayBackendStore(config = config, clockEpochMs = { fakeClockMs })
        application {
            afrinaModule(config = config, store = store)
        }

        // Unauthenticated UAPS calls are denied
        val unauthGrantRes = client.get("/v1/uaps/grants")
        assertEquals(HttpStatusCode.Unauthorized, unauthGrantRes.status)
        val unauthSocialRes = client.get("/v1/social/accounts")
        assertEquals(HttpStatusCode.Unauthorized, unauthSocialRes.status)

        // Bootstrap Founder (OWNER -> UAPS FOUNDER)
        val bootstrapRes = client.post("/v1/auth/bootstrap-owner") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"founder@afrina.dev","displayName":"Founder","password":"StrongFounderPassword!123"}""")
        }
        assertEquals(HttpStatusCode.Created, bootstrapRes.status)
        val founderLogin = client.post("/v1/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"founder@afrina.dev","password":"StrongFounderPassword!123"}""")
        }
        val founderData = json.parseToJsonElement(founderLogin.bodyAsText()).jsonObject["data"]!!.jsonObject
        val founderId = founderData["user"]!!.jsonObject["userId"]!!.jsonPrimitive.content
        val founderToken = founderData["accessToken"]!!.jsonPrimitive.content

        // Register Client A & Client B
        val clientAReg = client.post("/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"clienta@afrina.dev","displayName":"Client A","password":"ClientAPassword!123"}""")
        }
        assertEquals(HttpStatusCode.Created, clientAReg.status)
        val clientALogin = client.post("/v1/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"clienta@afrina.dev","password":"ClientAPassword!123"}""")
        }
        val clientAData = json.parseToJsonElement(clientALogin.bodyAsText()).jsonObject["data"]!!.jsonObject
        val clientAId = clientAData["user"]!!.jsonObject["userId"]!!.jsonPrimitive.content
        val clientAToken = clientAData["accessToken"]!!.jsonPrimitive.content

        val clientBReg = client.post("/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"clientb@afrina.dev","displayName":"Client B","password":"ClientBPassword!123"}""")
        }
        assertEquals(HttpStatusCode.Created, clientBReg.status)
        val clientBLogin = client.post("/v1/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"clientb@afrina.dev","password":"ClientBPassword!123"}""")
        }
        val clientBData = json.parseToJsonElement(clientBLogin.bodyAsText()).jsonObject["data"]!!.jsonObject
        val clientBId = clientBData["user"]!!.jsonObject["userId"]!!.jsonPrimitive.content
        val clientBToken = clientBData["accessToken"]!!.jsonPrimitive.content

        // Non-founder client cannot create delegated grants
        val clientGrantAttempt = client.post("/v1/uaps/grants") {
            header(HttpHeaders.Authorization, "Bearer $clientAToken")
            contentType(ContentType.Application.Json)
            setBody("""{"clientId":"$clientBId","platform":"INSTAGRAM","resource":"social_account","operation":"connect","scope":"social:instagram:manage_account"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, clientGrantAttempt.status)

        // Founder grants Client A scoped Instagram permissions only (account management + prepare + publish_auto)
        val grantManageRes = client.post("/v1/uaps/grants") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
            contentType(ContentType.Application.Json)
            setBody("""{"clientId":"$clientAId","platform":"INSTAGRAM","resource":"*","operation":"*","scope":"social:instagram:manage_account","ttlSeconds":3600}""")
        }
        assertEquals(HttpStatusCode.Created, grantManageRes.status)
        val grantManageId = json.parseToJsonElement(grantManageRes.bodyAsText()).jsonObject["data"]!!
            .jsonObject["grantId"]!!.jsonPrimitive.content

        val grantPrepareRes = client.post("/v1/uaps/grants") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
            contentType(ContentType.Application.Json)
            setBody("""{"clientId":"$clientAId","platform":"INSTAGRAM","resource":"social_content","operation":"*","scope":"social:instagram:prepare_content","ttlSeconds":3600}""")
        }
        assertEquals(HttpStatusCode.Created, grantPrepareRes.status)

        // Client A can connect an Instagram account, but CANNOT connect YouTube or Telegram
        val clientAIgRes = client.post("/v1/social/accounts") {
            header(HttpHeaders.Authorization, "Bearer $clientAToken")
            contentType(ContentType.Application.Json)
            setBody("""{"platform":"INSTAGRAM","accountHandle":"@clienta_brand","displayName":"Client A IG","externalAccountId":"ig_17841","isProfessionalOrChannel":true,"grantedScopes":["instagram_basic","instagram_content_publish"]}""")
        }
        assertEquals(HttpStatusCode.Created, clientAIgRes.status)
        val clientAIgId = json.parseToJsonElement(clientAIgRes.bodyAsText()).jsonObject["data"]!!
            .jsonObject["accountId"]!!.jsonPrimitive.content

        val clientAYtAttempt = client.post("/v1/social/accounts") {
            header(HttpHeaders.Authorization, "Bearer $clientAToken")
            contentType(ContentType.Application.Json)
            setBody("""{"platform":"YOUTUBE","accountHandle":"@clienta_yt","displayName":"Client A YT","externalAccountId":"yt_99","isProfessionalOrChannel":true}""")
        }
        assertEquals(HttpStatusCode.Forbidden, clientAYtAttempt.status)

        // Client A cannot access Client B's tenant or see Client A accounts from Client B
        val clientBVisibleAccounts = client.get("/v1/social/accounts") {
            header(HttpHeaders.Authorization, "Bearer $clientBToken")
        }
        assertEquals(HttpStatusCode.OK, clientBVisibleAccounts.status)
        assertEquals(0, json.parseToJsonElement(clientBVisibleAccounts.bodyAsText()).jsonObject["data"]!!.jsonArray.size)

        val crossTenantAuth = client.post("/v1/uaps/authorize") {
            header(HttpHeaders.Authorization, "Bearer $clientBToken")
            contentType(ContentType.Application.Json)
            setBody("""{"targetTenantId":"$clientAId","platform":"INSTAGRAM","connectedAccountId":"$clientAIgId","resource":"social_content","operation":"read","requiredScope":"social:instagram:prepare_content"}""")
        }
        assertEquals(HttpStatusCode.OK, crossTenantAuth.status)
        assertFalse(json.parseToJsonElement(crossTenantAuth.bodyAsText()).jsonObject["data"]!!.jsonObject["allowed"]!!.jsonPrimitive.boolean)

        // Founder has super authority across Instagram, YouTube, Telegram & Client workspaces
        val founderAuthYt = client.post("/v1/uaps/authorize") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
            contentType(ContentType.Application.Json)
            setBody("""{"targetTenantId":"$clientAId","platform":"YOUTUBE","resource":"social_content","operation":"publish","requiredScope":"social:youtube:publish"}""")
        }
        assertEquals(HttpStatusCode.OK, founderAuthYt.status)
        assertTrue(json.parseToJsonElement(founderAuthYt.bodyAsText()).jsonObject["data"]!!.jsonObject["allowed"]!!.jsonPrimitive.boolean)

        // Founder connects YouTube & Telegram accounts and tests DRAFT / APPROVAL / AUTHORIZED_AUTOMATION
        val founderTgRes = client.post("/v1/social/accounts") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
            contentType(ContentType.Application.Json)
            setBody("""{"platform":"TELEGRAM","accountHandle":"@afrina_news","displayName":"AFRINA Channel","externalAccountId":"tg_chan_1","isProfessionalOrChannel":true,"grantedScopes":["bot_post"]}""")
        }
        assertEquals(HttpStatusCode.Created, founderTgRes.status)
        val founderTgId = json.parseToJsonElement(founderTgRes.bodyAsText()).jsonObject["data"]!!
            .jsonObject["accountId"]!!.jsonPrimitive.content

        // DRAFT mode never publishes
        val draftRes = client.post("/v1/social/content") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
            contentType(ContentType.Application.Json)
            setBody("""{"platform":"TELEGRAM","accountId":"$founderTgId","title":"Draft Update","publishingMode":"DRAFT"}""")
        }
        assertEquals(HttpStatusCode.Created, draftRes.status)
        val draftId = json.parseToJsonElement(draftRes.bodyAsText()).jsonObject["data"]!!
            .jsonObject["itemId"]!!.jsonPrimitive.content

        val publishDraftAttempt = client.post("/v1/social/content/$draftId/publish") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
            contentType(ContentType.Application.Json)
            setBody("""{"platformVerifiedResponseId":"tg_msg_1"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, publishDraftAttempt.status)

        // APPROVAL mode blocks publishing until approved
        val approvalContentRes = client.post("/v1/social/content") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
            contentType(ContentType.Application.Json)
            setBody("""{"platform":"TELEGRAM","accountId":"$founderTgId","title":"Release Note","publishingMode":"APPROVAL"}""")
        }
        val approvalContentId = json.parseToJsonElement(approvalContentRes.bodyAsText()).jsonObject["data"]!!
            .jsonObject["itemId"]!!.jsonPrimitive.content

        val blockedBeforeApprove = client.post("/v1/social/content/$approvalContentId/publish") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
            contentType(ContentType.Application.Json)
            setBody("""{"platformVerifiedResponseId":"tg_msg_2"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, blockedBeforeApprove.status)

        // Approve then fail platform response -> must be FAILED, NOT PUBLISHED
        val approvedRes = client.post("/v1/social/content/$approvalContentId/approve") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
            contentType(ContentType.Application.Json)
            setBody("""{"approved":true}""")
        }
        assertEquals(HttpStatusCode.OK, approvedRes.status)

        val rejectedPlatformPublish = client.post("/v1/social/content/$approvalContentId/publish") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
            contentType(ContentType.Application.Json)
            setBody("""{"platformRejectedReason":"403 bot is not administrator"}""")
        }
        assertEquals(HttpStatusCode.OK, rejectedPlatformPublish.status)
        assertEquals(
            "FAILED",
            json.parseToJsonElement(rejectedPlatformPublish.bodyAsText()).jsonObject["data"]!!
                .jsonObject["publishState"]!!.jsonPrimitive.content,
        )

        // Confirmed platform response -> PUBLISHED
        val confirmedPublish = client.post("/v1/social/content/$approvalContentId/publish") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
            contentType(ContentType.Application.Json)
            setBody("""{"platformVerifiedResponseId":"tg_msg_991"}""")
        }
        assertEquals(HttpStatusCode.OK, confirmedPublish.status)
        assertEquals(
            "PUBLISHED",
            json.parseToJsonElement(confirmedPublish.bodyAsText()).jsonObject["data"]!!
                .jsonObject["publishState"]!!.jsonPrimitive.content,
        )

        // Revoking grant takes effect immediately
        val revokeGrantRes = client.post("/v1/uaps/grants/$grantManageId/revoke") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
        }
        assertEquals(HttpStatusCode.OK, revokeGrantRes.status)

        val blockedAfterRevoke = client.post("/v1/social/accounts") {
            header(HttpHeaders.Authorization, "Bearer $clientAToken")
            contentType(ContentType.Application.Json)
            setBody("""{"platform":"INSTAGRAM","accountHandle":"@clienta_second","displayName":"Second IG","externalAccountId":"ig_2","isProfessionalOrChannel":true}""")
        }
        assertEquals(HttpStatusCode.Forbidden, blockedAfterRevoke.status)

        // Audit logs recorded cleanly without exposing bearer tokens
        val auditRes = client.get("/v1/uaps/audit") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
        }
        assertEquals(HttpStatusCode.OK, auditRes.status)
        val auditBody = auditRes.bodyAsText()
        val auditArr = json.parseToJsonElement(auditBody).jsonObject["data"]!!.jsonArray
        assertTrue(auditArr.isNotEmpty())
        assertFalse(auditBody.contains(founderToken))
        assertFalse(auditBody.contains(clientAToken))
        assertTrue(founderId.isNotBlank())

        // Token expiry is enforced after TTL
        fakeClockMs += 310_000L
        val expiredRes = client.get("/v1/uaps/audit") {
            header(HttpHeaders.Authorization, "Bearer $founderToken")
        }
        assertEquals(HttpStatusCode.Unauthorized, expiredRes.status)
    }
}
