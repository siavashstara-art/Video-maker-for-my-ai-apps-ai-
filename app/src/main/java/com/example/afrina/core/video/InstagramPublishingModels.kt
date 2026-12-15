package com.example.afrina.core.video

enum class InstagramAccountStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED_OAUTH,
    TOKEN_EXPIRED,
    ERROR,
}

enum class InstagramPublishStatus {
    DRAFT,
    CONTAINER_PENDING,
    PROCESSING,
    READY_TO_PUBLISH,
    PUBLISHED,
    FAILED,
    MANUAL_FALLBACK_READY,
}

data class InstagramAccountProfile(
    val accountId: String,
    val username: String,
    val isProfessionalAccount: Boolean,
    val status: InstagramAccountStatus,
    val connectedAtEpochMs: Long,
    val tokenExpiresAtEpochMs: Long,
)

data class InstagramPublishRequest(
    val publicationId: String,
    val title: String,
    val videoFilePath: String,
    val caption: String,
    val hashtags: List<String>,
    val scheduledEpochMs: Long? = null,
)

data class InstagramPublishRecord(
    val publicationId: String,
    val title: String,
    val videoFilePath: String,
    val captionWithHashtags: String,
    val status: InstagramPublishStatus,
    val mediaContainerId: String? = null,
    val publishedMediaId: String? = null,
    val errorMessage: String? = null,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

data class ContentSeriesPlan(
    val seriesId: String,
    val seriesName: String,
    val subject: String,
    val totalEpisodes: Int,
    val presenterName: String,
    val episodes: List<SeriesEpisodeSpec>,
)

data class SeriesEpisodeSpec(
    val episodeNumber: Int,
    val episodeTitle: String,
    val prompt: String,
    val caption: String,
)
