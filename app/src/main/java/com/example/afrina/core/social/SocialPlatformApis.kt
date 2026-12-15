package com.example.afrina.core.social

import com.squareup.moshi.Json
import okhttp3.RequestBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

// --- 1. INSTAGRAM GRAPH API (Official Meta Graph API v21.0) ---

data class InstagramUserInspectDto(
    val id: String,
    val username: String? = null,
    @Json(name = "account_type") val accountType: String? = null,
    @Json(name = "followers_count") val followersCount: Long? = null,
    @Json(name = "media_count") val mediaCount: Int? = null,
)

data class InstagramIdResponseDto(
    val id: String,
)

data class InstagramContainerStatusDto(
    val id: String,
    @Json(name = "status_code") val statusCode: String? = null,
    val status: String? = null,
)

data class InstagramInsightsEnvelopeDto(
    val data: List<InstagramInsightMetricDto> = emptyList(),
)

data class InstagramInsightMetricDto(
    val name: String,
    val title: String? = null,
    val values: List<InstagramInsightValueDto> = emptyList(),
)

data class InstagramInsightValueDto(
    val value: Any? = null,
)

data class InstagramCommentsEnvelopeDto(
    val data: List<InstagramCommentDto> = emptyList(),
)

data class InstagramCommentDto(
    val id: String,
    val text: String? = null,
    val username: String? = null,
    val timestamp: String? = null,
)

interface InstagramGraphApiService {
    @GET("{igUserId}")
    suspend fun inspectProfessionalAccount(
        @Path("igUserId") igUserId: String,
        @Query("fields") fields: String = "id,username,account_type,followers_count,media_count",
        @Query("access_token") accessToken: String,
    ): Response<InstagramUserInspectDto>

    @FormUrlEncoded
    @POST("{igUserId}/media")
    suspend fun createMediaContainer(
        @Path("igUserId") igUserId: String,
        @Field("media_type") mediaType: String?,
        @Field("video_url") videoUrl: String?,
        @Field("image_url") imageUrl: String?,
        @Field("caption") caption: String,
        @Field("access_token") accessToken: String,
    ): Response<InstagramIdResponseDto>

    @GET("{containerId}")
    suspend fun checkContainerStatus(
        @Path("containerId") containerId: String,
        @Query("fields") fields: String = "id,status_code,status",
        @Query("access_token") accessToken: String,
    ): Response<InstagramContainerStatusDto>

    @FormUrlEncoded
    @POST("{igUserId}/media_publish")
    suspend fun publishMediaContainer(
        @Path("igUserId") igUserId: String,
        @Field("creation_id") creationId: String,
        @Field("access_token") accessToken: String,
    ): Response<InstagramIdResponseDto>

    @GET("{mediaId}/insights")
    suspend fun fetchMediaInsights(
        @Path("mediaId") mediaId: String,
        @Query("metric") metric: String = "reach,impressions,likes,comments,saved",
        @Query("access_token") accessToken: String,
    ): Response<InstagramInsightsEnvelopeDto>

    @GET("{mediaId}/comments")
    suspend fun listComments(
        @Path("mediaId") mediaId: String,
        @Query("fields") fields: String = "id,text,username,timestamp",
        @Query("access_token") accessToken: String,
    ): Response<InstagramCommentsEnvelopeDto>

    @FormUrlEncoded
    @POST("{commentId}/replies")
    suspend fun replyToComment(
        @Path("commentId") commentId: String,
        @Field("message") message: String,
        @Query("access_token") accessToken: String,
    ): Response<InstagramIdResponseDto>
}

// --- 2. YOUTUBE DATA API v3 (Official Google YouTube REST API) ---

data class YouTubeChannelsEnvelopeDto(
    val items: List<YouTubeChannelItemDto> = emptyList(),
)

data class YouTubeChannelItemDto(
    val id: String,
    val snippet: YouTubeChannelSnippetDto? = null,
    val statistics: YouTubeChannelStatisticsDto? = null,
)

data class YouTubeChannelSnippetDto(
    val title: String? = null,
    val customUrl: String? = null,
)

data class YouTubeChannelStatisticsDto(
    val subscriberCount: String? = null,
    val videoCount: String? = null,
    val viewCount: String? = null,
)

data class YouTubeVideoInsertRequestDto(
    val snippet: YouTubeVideoSnippetDto,
    val status: YouTubeVideoStatusDto,
)

data class YouTubeVideoUpdateRequestDto(
    val id: String,
    val snippet: YouTubeVideoSnippetDto,
    val status: YouTubeVideoStatusDto,
)

data class YouTubeVideoSnippetDto(
    val title: String,
    val description: String,
    val tags: List<String> = emptyList(),
    val categoryId: String = "28",
)

data class YouTubeVideoStatusDto(
    val privacyStatus: String = "private",
    val publishAt: String? = null,
)

data class YouTubeVideoResourceDto(
    val id: String,
    val snippet: YouTubeVideoSnippetDto? = null,
    val status: YouTubeVideoStatusDto? = null,
    val statistics: YouTubeVideoStatisticsDto? = null,
)

data class YouTubeVideoStatisticsDto(
    val viewCount: String? = null,
    val likeCount: String? = null,
    val commentCount: String? = null,
)

data class YouTubeVideosListEnvelopeDto(
    val items: List<YouTubeVideoResourceDto> = emptyList(),
)

interface YouTubeDataApiService {
    @GET("youtube/v3/channels")
    suspend fun getMyChannel(
        @Header("Authorization") bearerAuth: String,
        @Query("part") part: String = "snippet,statistics",
        @Query("mine") mine: Boolean = true,
    ): Response<YouTubeChannelsEnvelopeDto>

    @POST("upload/youtube/v3/videos")
    suspend fun initiateResumableUpload(
        @Header("Authorization") bearerAuth: String,
        @Query("uploadType") uploadType: String = "resumable",
        @Query("part") part: String = "snippet,status",
        @Body metadata: YouTubeVideoInsertRequestDto,
    ): Response<Unit>

    @POST("youtube/v3/videos")
    suspend fun insertVideoMetadata(
        @Header("Authorization") bearerAuth: String,
        @Query("part") part: String = "snippet,status",
        @Body metadata: YouTubeVideoInsertRequestDto,
    ): Response<YouTubeVideoResourceDto>

    @PUT("youtube/v3/videos")
    suspend fun updateVideoMetadata(
        @Header("Authorization") bearerAuth: String,
        @Query("part") part: String = "snippet,status",
        @Body metadata: YouTubeVideoUpdateRequestDto,
    ): Response<YouTubeVideoResourceDto>

    @POST("youtube/v3/thumbnails/set")
    suspend fun uploadThumbnail(
        @Header("Authorization") bearerAuth: String,
        @Query("videoId") videoId: String,
        @Body imageBody: RequestBody,
    ): Response<Unit>

    @GET("youtube/v3/videos")
    suspend fun getVideoStatusAndStats(
        @Header("Authorization") bearerAuth: String,
        @Query("part") part: String = "snippet,statistics,status",
        @Query("id") videoId: String,
    ): Response<YouTubeVideosListEnvelopeDto>
}

// --- 3. TELEGRAM BOT API (Official api.telegram.org) ---

data class TelegramApiEnvelopeDto<T>(
    val ok: Boolean,
    val result: T? = null,
    @Json(name = "error_code") val errorCode: Int? = null,
    val description: String? = null,
)

data class TelegramBotUserDto(
    val id: Long,
    @Json(name = "is_bot") val isBot: Boolean = true,
    @Json(name = "first_name") val firstName: String? = null,
    val username: String? = null,
)

data class TelegramChatMemberDto(
    val status: String? = null, // administrator, creator, member, restricted, left, kicked
    @Json(name = "can_post_messages") val canPostMessages: Boolean? = null,
)

data class TelegramMessageDto(
    @Json(name = "message_id") val messageId: Long,
    val text: String? = null,
    val date: Long? = null,
)

data class TelegramUpdateDto(
    @Json(name = "update_id") val updateId: Long,
    val message: TelegramMessageDto? = null,
)

data class TelegramSendMessageBody(
    @Json(name = "chat_id") val chatId: String,
    val text: String,
    @Json(name = "disable_notification") val disableNotification: Boolean = false,
)

data class TelegramSendPhotoBody(
    @Json(name = "chat_id") val chatId: String,
    val photo: String,
    val caption: String? = null,
)

data class TelegramSendVideoBody(
    @Json(name = "chat_id") val chatId: String,
    val video: String,
    val caption: String? = null,
)

interface TelegramBotApiService {
    @GET("bot{token}/getMe")
    suspend fun getMe(
        @Path(value = "token", encoded = true) botToken: String,
    ): Response<TelegramApiEnvelopeDto<TelegramBotUserDto>>

    @GET("bot{token}/getChatMember")
    suspend fun getChatMember(
        @Path(value = "token", encoded = true) botToken: String,
        @Query("chat_id") chatId: String,
        @Query("user_id") userId: Long,
    ): Response<TelegramApiEnvelopeDto<TelegramChatMemberDto>>

    @POST("bot{token}/sendMessage")
    suspend fun sendMessage(
        @Path(value = "token", encoded = true) botToken: String,
        @Body body: TelegramSendMessageBody,
    ): Response<TelegramApiEnvelopeDto<TelegramMessageDto>>

    @POST("bot{token}/sendPhoto")
    suspend fun sendPhoto(
        @Path(value = "token", encoded = true) botToken: String,
        @Body body: TelegramSendPhotoBody,
    ): Response<TelegramApiEnvelopeDto<TelegramMessageDto>>

    @POST("bot{token}/sendVideo")
    suspend fun sendVideo(
        @Path(value = "token", encoded = true) botToken: String,
        @Body body: TelegramSendVideoBody,
    ): Response<TelegramApiEnvelopeDto<TelegramMessageDto>>

    @GET("bot{token}/getUpdates")
    suspend fun getUpdates(
        @Path(value = "token", encoded = true) botToken: String,
        @Query("offset") offset: Long? = null,
        @Query("limit") limit: Int = 20,
    ): Response<TelegramApiEnvelopeDto<List<TelegramUpdateDto>>>
}
