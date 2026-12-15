package com.afrina.server.errors

import com.afrina.server.models.ServerErrorCode
import io.ktor.http.HttpStatusCode

open class AfrinaServerException(
    val code: ServerErrorCode,
    val httpStatus: HttpStatusCode,
    override val message: String,
    val retryable: Boolean = false,
) : RuntimeException(message)

class ValidationException(message: String) :
    AfrinaServerException(ServerErrorCode.VALIDATION_ERROR, HttpStatusCode.BadRequest, message)

class AuthenticationException(message: String) :
    AfrinaServerException(ServerErrorCode.AUTHENTICATION_ERROR, HttpStatusCode.Unauthorized, message)

class AuthorizationException(message: String) :
    AfrinaServerException(ServerErrorCode.AUTHORIZATION_ERROR, HttpStatusCode.Forbidden, message)

class InsufficientApprovalException(message: String) :
    AfrinaServerException(ServerErrorCode.INSUFFICIENT_APPROVAL, HttpStatusCode.PaymentRequired, message)

class CapabilityUnavailableException(message: String) :
    AfrinaServerException(ServerErrorCode.CAPABILITY_UNAVAILABLE, HttpStatusCode.ServiceUnavailable, message)

class ProviderFailureException(message: String, retryable: Boolean = true) :
    AfrinaServerException(ServerErrorCode.PROVIDER_ERROR, HttpStatusCode.BadGateway, message, retryable)

class RateLimitExceededException(
    message: String,
    val retryAfterSeconds: Long = 1L,
) : AfrinaServerException(ServerErrorCode.RATE_LIMIT_EXCEEDED, HttpStatusCode.TooManyRequests, message, retryable = true)

class InfrastructureException(message: String) :
    AfrinaServerException(ServerErrorCode.INFRASTRUCTURE_ERROR, HttpStatusCode.InternalServerError, message)
