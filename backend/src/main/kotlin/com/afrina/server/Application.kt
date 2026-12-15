package com.afrina.server

import com.afrina.server.config.ServerConfig
import com.afrina.server.errors.AfrinaServerException
import com.afrina.server.models.ApiEnvelope
import com.afrina.server.models.ApiErrorDetail
import com.afrina.server.models.ApiErrorEnvelope
import com.afrina.server.models.BootstrapOwnerRequest
import com.afrina.server.models.LoginRequest
import com.afrina.server.models.LogoutRequest
import com.afrina.server.models.RefreshTokenRequest
import com.afrina.server.models.RegisterRequest
import com.afrina.server.models.ServerErrorCode
import com.afrina.server.security.MultiDimensionRateLimiter
import com.afrina.server.store.GatewayBackendStore
import com.afrina.server.store.GatewayEvaluationRequest
import com.afrina.server.uaps.ConnectSocialAccountRequest
import com.afrina.server.uaps.CreateClientGrantRequest
import com.afrina.server.uaps.CreateSocialContentRequest
import com.afrina.server.uaps.PublishSocialContentRequest
import com.afrina.server.uaps.UapsAuthorizeRequest
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class ApprovalDecisionPayload(
    val approved: Boolean,
    val reason: String? = null,
)

fun main() {
    val config = ServerConfig()
    embeddedServer(Netty, host = config.host, port = config.port) {
        afrinaModule(config = config)
    }.start(wait = true)
}

fun Application.afrinaModule(
    config: ServerConfig = ServerConfig(),
    store: GatewayBackendStore = GatewayBackendStore(config),
    rateLimiter: MultiDimensionRateLimiter = MultiDimensionRateLimiter(
        ipLimitPerMinute = config.ipRateLimitPerMinute,
        userLimitPerMinute = config.userRateLimitPerMinute,
        defaultAppLimitPerMinute = config.appRateLimitPerMinute,
        endpointLimitPerMinute = config.endpointRateLimitPerMinute,
    ),
) {
    install(ContentNegotiation) {
        json(
            Json {
                ignoreUnknownKeys = true
                prettyPrint = false
                encodeDefaults = true
            }
        )
    }

    install(CallLogging)

    install(CORS) {
        allowMethod(HttpMethod.Get)
        allowMethod(HttpMethod.Post)
        allowHeader(HttpHeaders.Authorization)
        allowHeader(HttpHeaders.ContentType)
        config.corsAllowedOrigins.forEach { origin ->
            allowHost(origin.removePrefix("https://").removePrefix("http://"))
        }
    }

    install(StatusPages) {
        exception<AfrinaServerException> { call, cause ->
            val requestId = UUID.randomUUID().toString().take(8)
            call.respond(
                cause.httpStatus,
                ApiErrorEnvelope(
                    ok = false,
                    requestId = requestId,
                    error = ApiErrorDetail(
                        code = cause.code,
                        message = cause.message,
                        retryable = cause.retryable,
                    ),
                ),
            )
        }
        exception<Throwable> { call, cause ->
            val requestId = UUID.randomUUID().toString().take(8)
            call.respond(
                HttpStatusCode.InternalServerError,
                ApiErrorEnvelope(
                    ok = false,
                    requestId = requestId,
                    error = ApiErrorDetail(
                        code = ServerErrorCode.INFRASTRUCTURE_ERROR,
                        message = cause.message ?: "Unexpected server error",
                        retryable = false,
                    ),
                ),
            )
        }
    }

    routing {
        get("/v1/system/health") {
            val reqId = UUID.randomUUID().toString().take(8)
            rateLimiter.checkIp(call.request.origin.remoteAddress)
            call.respond(ApiEnvelope(requestId = reqId, data = store.healthStatus()))
        }

        post("/v1/auth/bootstrap-owner") {
            val reqId = UUID.randomUUID().toString().take(8)
            rateLimiter.checkIp(call.request.origin.remoteAddress)
            val body = call.receive<BootstrapOwnerRequest>()
            val result = store.bootstrapOwner(body)
            call.respond(HttpStatusCode.Created, ApiEnvelope(requestId = reqId, data = result))
        }

        post("/v1/auth/register") {
            val reqId = UUID.randomUUID().toString().take(8)
            rateLimiter.checkIp(call.request.origin.remoteAddress)
            val body = call.receive<RegisterRequest>()
            val user = store.registerStandardUser(body.email, body.displayName, body.password)
            call.respond(HttpStatusCode.Created, ApiEnvelope(requestId = reqId, data = user))
        }

        post("/v1/auth/login") {
            val reqId = UUID.randomUUID().toString().take(8)
            rateLimiter.checkIp(call.request.origin.remoteAddress)
            val body = call.receive<LoginRequest>()
            val tokens = store.login(body)
            call.respond(ApiEnvelope(requestId = reqId, data = tokens))
        }

        post("/v1/auth/refresh") {
            val reqId = UUID.randomUUID().toString().take(8)
            rateLimiter.checkIp(call.request.origin.remoteAddress)
            val body = call.receive<RefreshTokenRequest>()
            val tokens = store.refresh(body)
            call.respond(ApiEnvelope(requestId = reqId, data = tokens))
        }

        post("/v1/auth/logout") {
            val reqId = UUID.randomUUID().toString().take(8)
            val authHeader = call.request.headers[HttpHeaders.Authorization]
            val body = runCatching { call.receive<LogoutRequest>() }.getOrNull()
            val response = store.logout(authHeader, body?.refreshToken)
            call.respond(ApiEnvelope(requestId = reqId, data = response))
        }

        get("/v1/gateway/capabilities") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            call.respond(ApiEnvelope(requestId = reqId, data = store.capabilityMatrix()))
        }

        post("/v1/gateway/evaluate") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            rateLimiter.checkApp(claims.appId, config.appRateLimitPerMinute)
            val body = call.receive<GatewayEvaluationRequest>()
            val decision = store.evaluateGatewayAction(claims, body)
            call.respond(ApiEnvelope(requestId = reqId, data = decision))
        }

        post("/v1/gateway/approvals/{approvalId}") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            val approvalId = call.parameters["approvalId"].orEmpty()
            val decision = call.receive<ApprovalDecisionPayload>()
            val resolved = store.resolveApproval(claims, approvalId, decision.approved)
            call.respond(ApiEnvelope(requestId = reqId, data = resolved))
        }

        get("/v1/gateway/approvals") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            call.respond(ApiEnvelope(requestId = reqId, data = store.listPendingApprovals()))
        }

        get("/v1/gateway/audit") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            call.respond(ApiEnvelope(requestId = reqId, data = store.listAuditLogs()))
        }

        // --- UNIVERSAL AUTHORITY & PERMISSION SYSTEM (UAPS) ---
        post("/v1/uaps/grants") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            val body = call.receive<CreateClientGrantRequest>()
            val grant = store.grantClientPermission(claims, body)
            call.respond(HttpStatusCode.Created, ApiEnvelope(requestId = reqId, data = grant))
        }

        post("/v1/uaps/grants/{grantId}/revoke") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            val grantId = call.parameters["grantId"].orEmpty()
            val updated = store.revokeClientPermission(claims, grantId)
            call.respond(ApiEnvelope(requestId = reqId, data = updated))
        }

        get("/v1/uaps/grants") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            call.respond(ApiEnvelope(requestId = reqId, data = store.listClientGrants(claims)))
        }

        post("/v1/uaps/authorize") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            val body = call.receive<UapsAuthorizeRequest>()
            val decision = store.authorizeUniversalAction(claims, body)
            call.respond(ApiEnvelope(requestId = reqId, data = decision))
        }

        get("/v1/uaps/audit") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            call.respond(ApiEnvelope(requestId = reqId, data = store.listUniversalAuditEntries(claims)))
        }

        // --- AFRINA SOCIAL HUB (INSTAGRAM, YOUTUBE, TELEGRAM ONLY) ---
        post("/v1/social/accounts") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            val body = call.receive<ConnectSocialAccountRequest>()
            val tenantParam = call.request.queryParameters["tenantId"] ?: claims.sub
            val account = store.connectSocialAccount(claims, body, tenantParam)
            call.respond(HttpStatusCode.Created, ApiEnvelope(requestId = reqId, data = account))
        }

        get("/v1/social/accounts") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            call.respond(ApiEnvelope(requestId = reqId, data = store.listSocialAccounts(claims)))
        }

        post("/v1/social/accounts/{accountId}/revoke") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            val accountId = call.parameters["accountId"].orEmpty()
            val updated = store.revokeSocialAccount(claims, accountId)
            call.respond(ApiEnvelope(requestId = reqId, data = updated))
        }

        post("/v1/social/content") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            val body = call.receive<CreateSocialContentRequest>()
            val tenantParam = call.request.queryParameters["tenantId"] ?: claims.sub
            val item = store.createSocialContent(claims, body, tenantParam)
            call.respond(HttpStatusCode.Created, ApiEnvelope(requestId = reqId, data = item))
        }

        get("/v1/social/content") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            call.respond(ApiEnvelope(requestId = reqId, data = store.listSocialContent(claims)))
        }

        post("/v1/social/content/{itemId}/approve") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            val itemId = call.parameters["itemId"].orEmpty()
            val decision = call.receive<ApprovalDecisionPayload>()
            val item = store.approveSocialContent(claims, itemId, decision.approved)
            call.respond(ApiEnvelope(requestId = reqId, data = item))
        }

        post("/v1/social/content/{itemId}/publish") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            val itemId = call.parameters["itemId"].orEmpty()
            val body = runCatching { call.receive<PublishSocialContentRequest>() }.getOrDefault(PublishSocialContentRequest())
            val item = store.publishSocialContent(claims, itemId, body)
            call.respond(ApiEnvelope(requestId = reqId, data = item))
        }

        get("/v1/social/analytics") {
            val reqId = UUID.randomUUID().toString().take(8)
            val claims = store.verifyAccessToken(call.request.headers[HttpHeaders.Authorization].orEmpty())
            rateLimiter.checkUser(claims.sub)
            call.respond(ApiEnvelope(requestId = reqId, data = store.socialAnalytics(claims)))
        }
    }
}
