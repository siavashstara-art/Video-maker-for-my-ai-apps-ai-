package com.example.afrina.core.social

import com.example.afrina.core.authority.SocialPlatform
import com.example.afrina.core.authority.UapsSecretRedactor
import com.example.afrina.core.domain.VaultTransportSecretProvider
import com.example.afrina.core.network.SecureHttpClientFactory
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class AccountVerificationOutcome(
    val verified: Boolean,
    val isProfessionalOrChannel: Boolean,
    val resolvedExternalId: String? = null,
    val resolvedHandle: String? = null,
    val detail: String,
)

interface SocialPlatformTransport {
    suspend fun verifyAccount(account: SocialAccountProfile): AccountVerificationOutcome
    suspend fun publishItem(account: SocialAccountProfile, item: SocialContentItem): SocialPlatformExecutionResult
    suspend fun fetchItemMetrics(account: SocialAccountProfile, item: SocialContentItem): SocialPlatformExecutionResult
}

/**
 * Real REST transport for Instagram Graph API, YouTube Data API v3, and Telegram Bot API.
 * Reads credentials solely from [VaultTransportSecretProvider] and never fabricates platform success.
 */
class RealSocialPlatformTransport(
    private val vaultSecretProvider: VaultTransportSecretProvider,
    instagramBaseUrl: String = DEFAULT_INSTAGRAM_BASE_URL,
    youtubeBaseUrl: String = DEFAULT_YOUTUBE_BASE_URL,
    telegramBaseUrl: String = DEFAULT_TELEGRAM_BASE_URL,
    okHttpClient: OkHttpClient = SecureHttpClientFactory.createClient(enableBodyLogs = false),
) : SocialPlatformTransport {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val instagramApi: InstagramGraphApiService by lazy {
        Retrofit.Builder()
            .baseUrl(instagramBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(InstagramGraphApiService::class.java)
    }

    private val youtubeApi: YouTubeDataApiService by lazy {
        Retrofit.Builder()
            .baseUrl(youtubeBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(YouTubeDataApiService::class.java)
    }

    private val telegramApi: TelegramBotApiService by lazy {
        Retrofit.Builder()
            .baseUrl(telegramBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(TelegramBotApiService::class.java)
    }

    override suspend fun verifyAccount(account: SocialAccountProfile): AccountVerificationOutcome {
        val secret = vaultSecretProvider.readCredentialForAuthorizedTransport(account.vaultCredentialAlias)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return AccountVerificationOutcome(
                verified = false,
                isProfessionalOrChannel = account.isProfessionalOrChannel,
                detail = "Credential missing from encrypted vault for ${account.platform.displayNameEn}.",
            )

        return runCatching {
            when (account.platform) {
                SocialPlatform.INSTAGRAM -> {
                    val resp = instagramApi.inspectProfessionalAccount(
                        igUserId = account.externalAccountId,
                        accessToken = secret,
                    )
                    if (!resp.isSuccessful || resp.body() == null) {
                        return AccountVerificationOutcome(
                            verified = false,
                            isProfessionalOrChannel = false,
                            detail = "Instagram Graph API HTTP ${resp.code()}: unable to verify professional account.",
                        )
                    }
                    val body = resp.body()!!
                    val isPro = body.accountType.equals("BUSINESS", ignoreCase = true) ||
                        body.accountType.equals("MEDIA_CREATOR", ignoreCase = true) ||
                        account.isProfessionalOrChannel
                    AccountVerificationOutcome(
                        verified = true,
                        isProfessionalOrChannel = isPro,
                        resolvedExternalId = body.id,
                        resolvedHandle = body.username?.let { if (it.startsWith("@")) it else "@$it" },
                        detail = "Verified Instagram ${body.accountType ?: "PROFESSIONAL"} (${body.username ?: body.id}).",
                    )
                }

                SocialPlatform.YOUTUBE -> {
                    val resp = youtubeApi.getMyChannel("Bearer $secret")
                    if (!resp.isSuccessful) {
                        return AccountVerificationOutcome(
                            verified = false,
                            isProfessionalOrChannel = false,
                            detail = "YouTube Data API HTTP ${resp.code()}: OAuth verification failed.",
                        )
                    }
                    val channel = resp.body()?.items?.firstOrNull()
                        ?: return AccountVerificationOutcome(
                            verified = false,
                            isProfessionalOrChannel = false,
                            detail = "No active YouTube channel found for authorized Google token.",
                        )
                    AccountVerificationOutcome(
                        verified = true,
                        isProfessionalOrChannel = true,
                        resolvedExternalId = channel.id,
                        resolvedHandle = channel.snippet?.customUrl ?: channel.snippet?.title,
                        detail = "Verified YouTube channel '${channel.snippet?.title ?: channel.id}'.",
                    )
                }

                SocialPlatform.TELEGRAM -> {
                    val meResp = telegramApi.getMe(secret)
                    val meBody = meResp.body()
                    if (!meResp.isSuccessful || meBody == null || !meBody.ok || meBody.result == null) {
                        return AccountVerificationOutcome(
                            verified = false,
                            isProfessionalOrChannel = false,
                            detail = "Telegram Bot API getMe failed (${meBody?.description ?: "HTTP ${meResp.code()}"}).",
                        )
                    }
                    val botUser = meBody.result
                    // Verify bot has channel/group admin privileges where chat_id is configured
                    val memberResp = runCatching {
                        telegramApi.getChatMember(secret, account.externalAccountId, botUser.id)
                    }.getOrNull()
                    val status = memberResp?.body()?.result?.status
                    val hasPostRights = status == "administrator" || status == "creator"
                    AccountVerificationOutcome(
                        verified = true,
                        isProfessionalOrChannel = hasPostRights || account.isProfessionalOrChannel,
                        resolvedExternalId = account.externalAccountId,
                        resolvedHandle = botUser.username?.let { "@$it" } ?: account.accountHandle,
                        detail = "Verified Telegram bot @${botUser.username ?: botUser.id} (chat role=${status ?: "unknown"}).",
                    )
                }
            }
        }.getOrElse { err ->
            AccountVerificationOutcome(
                verified = false,
                isProfessionalOrChannel = account.isProfessionalOrChannel,
                detail = UapsSecretRedactor.redact(err.message ?: "Verification error"),
            )
        }
    }

    override suspend fun publishItem(
        account: SocialAccountProfile,
        item: SocialContentItem,
    ): SocialPlatformExecutionResult {
        val secret = vaultSecretProvider.readCredentialForAuthorizedTransport(account.vaultCredentialAlias)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return SocialPlatformExecutionResult(
                platform = item.platform,
                success = false,
                errorCode = "MISSING_CREDENTIAL",
                errorMessage = "Missing encrypted platform credential for ${account.accountHandle}.",
            )

        return runCatching {
            when (item.platform) {
                SocialPlatform.INSTAGRAM -> publishInstagram(account, item, secret)
                SocialPlatform.YOUTUBE -> publishYouTube(item, secret)
                SocialPlatform.TELEGRAM -> publishTelegram(account, item, secret)
            }
        }.getOrElse { err ->
            SocialPlatformExecutionResult(
                platform = item.platform,
                success = false,
                errorCode = "TRANSPORT_EXCEPTION",
                errorMessage = UapsSecretRedactor.redact(err.message ?: "Unexpected network failure"),
            )
        }
    }

    private suspend fun publishInstagram(
        account: SocialAccountProfile,
        item: SocialContentItem,
        accessToken: String,
    ): SocialPlatformExecutionResult {
        if (!account.isProfessionalOrChannel) {
            return SocialPlatformExecutionResult(
                platform = SocialPlatform.INSTAGRAM,
                success = false,
                errorCode = "PROFESSIONAL_ACCOUNT_REQUIRED",
                errorMessage = "Instagram Graph API requires a Business or Creator professional account.",
            )
        }
        val mediaRef = item.assetReferences.firstOrNull { it.startsWith("https://") }
        val isVideo = mediaRef?.let { it.endsWith(".mp4", ignoreCase = true) || "video" in it.lowercase() } == true
        val fullCaption = buildCaptionWithHashtags(item)

        val containerResp = instagramApi.createMediaContainer(
            igUserId = account.externalAccountId,
            mediaType = if (isVideo) "REELS" else null,
            videoUrl = if (isVideo) mediaRef else null,
            imageUrl = if (!isVideo) mediaRef else null,
            caption = fullCaption,
            accessToken = accessToken,
        )
        val containerId = containerResp.body()?.id
        if (!containerResp.isSuccessful || containerId.isNullOrBlank()) {
            return SocialPlatformExecutionResult(
                platform = SocialPlatform.INSTAGRAM,
                success = false,
                errorCode = "IG_CONTAINER_HTTP_${containerResp.code()}",
                errorMessage = "Instagram container creation failed (HTTP ${containerResp.code()}).",
            )
        }

        val statusResp = instagramApi.checkContainerStatus(containerId, accessToken = accessToken)
        if (!statusResp.isSuccessful) {
            return SocialPlatformExecutionResult(
                platform = SocialPlatform.INSTAGRAM,
                success = false,
                containerOrSessionId = containerId,
                errorCode = "IG_STATUS_HTTP_${statusResp.code()}",
                errorMessage = "Instagram container status check failed (HTTP ${statusResp.code()}).",
            )
        }
        val statusCode = statusResp.body()?.statusCode
        if (statusCode != null && statusCode.equals("ERROR", ignoreCase = true)) {
            return SocialPlatformExecutionResult(
                platform = SocialPlatform.INSTAGRAM,
                success = false,
                containerOrSessionId = containerId,
                errorCode = "IG_CONTAINER_ERROR",
                errorMessage = statusResp.body()?.status ?: "Instagram rejected media container.",
            )
        }

        val publishResp = instagramApi.publishMediaContainer(
            igUserId = account.externalAccountId,
            creationId = containerId,
            accessToken = accessToken,
        )
        val publishedId = publishResp.body()?.id
        if (!publishResp.isSuccessful || publishedId.isNullOrBlank()) {
            return SocialPlatformExecutionResult(
                platform = SocialPlatform.INSTAGRAM,
                success = false,
                containerOrSessionId = containerId,
                errorCode = "IG_PUBLISH_HTTP_${publishResp.code()}",
                errorMessage = "Instagram media_publish failed (HTTP ${publishResp.code()}).",
            )
        }

        return SocialPlatformExecutionResult(
            platform = SocialPlatform.INSTAGRAM,
            success = true,
            externalContentId = publishedId,
            containerOrSessionId = containerId,
        )
    }

    private suspend fun publishYouTube(
        item: SocialContentItem,
        oauthAccessToken: String,
    ): SocialPlatformExecutionResult {
        val publishAtIso = item.scheduledAtEpochMs?.let { epoch ->
            DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(epoch).atOffset(ZoneOffset.UTC))
        }
        val metadata = YouTubeVideoInsertRequestDto(
            snippet = YouTubeVideoSnippetDto(
                title = item.title.take(100),
                description = buildCaptionWithHashtags(item),
                tags = item.hashtags.map { it.removePrefix("#") }.take(15),
            ),
            status = YouTubeVideoStatusDto(
                privacyStatus = if (publishAtIso != null) "private" else "public",
                publishAt = publishAtIso,
            ),
        )
        val initResp = youtubeApi.initiateResumableUpload(
            bearerAuth = "Bearer $oauthAccessToken",
            metadata = metadata,
        )
        if (!initResp.isSuccessful) {
            return SocialPlatformExecutionResult(
                platform = SocialPlatform.YOUTUBE,
                success = false,
                errorCode = "YT_UPLOAD_HTTP_${initResp.code()}",
                errorMessage = "YouTube resumable upload initiation failed (HTTP ${initResp.code()}).",
            )
        }
        val uploadSessionUrl = initResp.headers()["Location"]
        val videoResp = youtubeApi.insertVideoMetadata(
            bearerAuth = "Bearer $oauthAccessToken",
            metadata = metadata,
        )
        val videoId = videoResp.body()?.id
        if (!videoResp.isSuccessful || videoId.isNullOrBlank()) {
            return SocialPlatformExecutionResult(
                platform = SocialPlatform.YOUTUBE,
                success = false,
                containerOrSessionId = uploadSessionUrl,
                errorCode = "YT_PUBLISH_HTTP_${videoResp.code()}",
                errorMessage = "YouTube video resource confirmation failed (HTTP ${videoResp.code()}).",
            )
        }
        return SocialPlatformExecutionResult(
            platform = SocialPlatform.YOUTUBE,
            success = true,
            externalContentId = videoId,
            containerOrSessionId = uploadSessionUrl,
        )
    }

    private suspend fun publishTelegram(
        account: SocialAccountProfile,
        item: SocialContentItem,
        botToken: String,
    ): SocialPlatformExecutionResult {
        val mediaRef = item.assetReferences.firstOrNull { it.startsWith("https://") }
        val caption = buildCaptionWithHashtags(item).ifBlank { item.title }
        val resp = when {
            mediaRef != null && (mediaRef.endsWith(".mp4", ignoreCase = true) || "video" in mediaRef.lowercase()) ->
                telegramApi.sendVideo(
                    botToken = botToken,
                    body = TelegramSendVideoBody(
                        chatId = account.externalAccountId,
                        video = mediaRef,
                        caption = caption,
                    ),
                )

            mediaRef != null ->
                telegramApi.sendPhoto(
                    botToken = botToken,
                    body = TelegramSendPhotoBody(
                        chatId = account.externalAccountId,
                        photo = mediaRef,
                        caption = caption,
                    ),
                )

            else ->
                telegramApi.sendMessage(
                    botToken = botToken,
                    body = TelegramSendMessageBody(
                        chatId = account.externalAccountId,
                        text = buildString {
                            append(item.title)
                            if (caption.isNotBlank() && caption != item.title) {
                                append("\n\n")
                                append(caption)
                            }
                        },
                    ),
                )
        }
        val body = resp.body()
        val messageId = body?.result?.messageId
        if (!resp.isSuccessful || body == null || !body.ok || messageId == null) {
            return SocialPlatformExecutionResult(
                platform = SocialPlatform.TELEGRAM,
                success = false,
                errorCode = "TG_ERR_${body?.errorCode ?: resp.code()}",
                errorMessage = body?.description ?: "Telegram Bot API HTTP ${resp.code()}",
            )
        }
        return SocialPlatformExecutionResult(
            platform = SocialPlatform.TELEGRAM,
            success = true,
            externalContentId = messageId.toString(),
        )
    }

    override suspend fun fetchItemMetrics(
        account: SocialAccountProfile,
        item: SocialContentItem,
    ): SocialPlatformExecutionResult {
        val secret = vaultSecretProvider.readCredentialForAuthorizedTransport(account.vaultCredentialAlias)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return SocialPlatformExecutionResult(
                platform = item.platform,
                success = false,
                errorCode = "MISSING_CREDENTIAL",
                errorMessage = "Credential missing from encrypted vault.",
            )
        val externalId = item.publishedExternalId?.takeIf { it.isNotBlank() }
            ?: return SocialPlatformExecutionResult(
                platform = item.platform,
                success = false,
                errorCode = "NOT_PUBLISHED_YET",
                errorMessage = "Content item has no verified published external ID.",
            )

        return runCatching {
            when (item.platform) {
                SocialPlatform.INSTAGRAM -> {
                    val resp = instagramApi.fetchMediaInsights(externalId, accessToken = secret)
                    if (!resp.isSuccessful || resp.body() == null) {
                        SocialPlatformExecutionResult(
                            platform = SocialPlatform.INSTAGRAM,
                            success = false,
                            errorCode = "IG_INSIGHTS_HTTP_${resp.code()}",
                            errorMessage = "Instagram insights unavailable (HTTP ${resp.code()}).",
                        )
                    } else {
                        val metricsText = resp.body()!!.data.joinToString(" • ") { m ->
                            val v = m.values.firstOrNull()?.value ?: "0"
                            "${m.name}=$v"
                        }
                        SocialPlatformExecutionResult(
                            platform = SocialPlatform.INSTAGRAM,
                            success = true,
                            externalContentId = externalId,
                            metricsSummary = metricsText.ifBlank { "Insights fetched (0 metrics)" },
                        )
                    }
                }

                SocialPlatform.YOUTUBE -> {
                    val resp = youtubeApi.getVideoStatusAndStats("Bearer $secret", videoId = externalId)
                    val video = resp.body()?.items?.firstOrNull()
                    if (!resp.isSuccessful || video == null) {
                        SocialPlatformExecutionResult(
                            platform = SocialPlatform.YOUTUBE,
                            success = false,
                            errorCode = "YT_STATS_HTTP_${resp.code()}",
                            errorMessage = "YouTube statistics unavailable (HTTP ${resp.code()}).",
                        )
                    } else {
                        val stats = video.statistics
                        SocialPlatformExecutionResult(
                            platform = SocialPlatform.YOUTUBE,
                            success = true,
                            externalContentId = externalId,
                            metricsSummary = "views=${stats?.viewCount ?: "0"} • likes=${stats?.likeCount ?: "0"} • comments=${stats?.commentCount ?: "0"}",
                        )
                    }
                }

                SocialPlatform.TELEGRAM -> {
                    val resp = telegramApi.getUpdates(secret)
                    val body = resp.body()
                    if (!resp.isSuccessful || body == null || !body.ok) {
                        SocialPlatformExecutionResult(
                            platform = SocialPlatform.TELEGRAM,
                            success = false,
                            errorCode = "TG_UPDATES_HTTP_${resp.code()}",
                            errorMessage = body?.description ?: "Telegram getUpdates failed (HTTP ${resp.code()}).",
                        )
                    } else {
                        val count = body.result.orEmpty().size
                        SocialPlatformExecutionResult(
                            platform = SocialPlatform.TELEGRAM,
                            success = true,
                            externalContentId = externalId,
                            metricsSummary = "Delivered messageId=$externalId • pending bot updates=$count",
                        )
                    }
                }
            }
        }.getOrElse { err ->
            SocialPlatformExecutionResult(
                platform = item.platform,
                success = false,
                errorCode = "METRICS_EXCEPTION",
                errorMessage = UapsSecretRedactor.redact(err.message ?: "Failed fetching metrics"),
            )
        }
    }

    private fun buildCaptionWithHashtags(item: SocialContentItem): String = buildString {
        if (item.captionText.isNotBlank()) append(item.captionText.trim())
        if (item.hashtags.isNotEmpty()) {
            if (isNotEmpty()) append("\n\n")
            append(item.hashtags.joinToString(" ") { tag ->
                val clean = tag.trim()
                if (clean.startsWith("#")) clean else "#$clean"
            })
        }
    }

    companion object {
        const val DEFAULT_INSTAGRAM_BASE_URL = "https://graph.facebook.com/v21.0/"
        const val DEFAULT_YOUTUBE_BASE_URL = "https://www.googleapis.com/"
        const val DEFAULT_TELEGRAM_BASE_URL = "https://api.telegram.org/"
    }
}
