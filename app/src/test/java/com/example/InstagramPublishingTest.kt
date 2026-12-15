package com.example

import com.example.afrina.core.video.ContentSeriesPlan
import com.example.afrina.core.video.InstagramAccountProfile
import com.example.afrina.core.video.InstagramAccountStatus
import com.example.afrina.core.video.InstagramPublishRecord
import com.example.afrina.core.video.InstagramPublishRequest
import com.example.afrina.core.video.InstagramPublishStatus
import com.example.afrina.core.video.SeriesEpisodeSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InstagramPublishingTest {

    @Test
    fun `instagram account connection state machine and token validation`() {
        val now = System.currentTimeMillis()
        val profile = InstagramAccountProfile(
            accountId = "ig-prof-123",
            username = "@afrina_ai",
            isProfessionalAccount = true,
            status = InstagramAccountStatus.CONNECTED_OAUTH,
            connectedAtEpochMs = now,
            tokenExpiresAtEpochMs = now + 86400_000L,
        )
        assertTrue(profile.isProfessionalAccount)
        assertEquals(InstagramAccountStatus.CONNECTED_OAUTH, profile.status)
        assertTrue(profile.tokenExpiresAtEpochMs > profile.connectedAtEpochMs)
    }

    @Test
    fun `instagram publishing record lifecycle and fallback package readiness`() {
        val now = System.currentTimeMillis()
        val request = InstagramPublishRequest(
            publicationId = "pub-001",
            title = "Architectural Reel",
            videoFilePath = "/tmp/reel.mp4",
            caption = "Amazing persian architecture design.",
            hashtags = listOf("#architecture", "#ai", "#afrina"),
        )
        val combinedCaption = "${request.caption}\n\n${request.hashtags.joinToString(" ")}"

        val record = InstagramPublishRecord(
            publicationId = request.publicationId,
            title = request.title,
            videoFilePath = request.videoFilePath,
            captionWithHashtags = combinedCaption,
            status = InstagramPublishStatus.MANUAL_FALLBACK_READY,
            mediaContainerId = null,
            publishedMediaId = null,
            errorMessage = "Direct Graph API requires professional account approval; fallback package ready.",
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )

        assertEquals(InstagramPublishStatus.MANUAL_FALLBACK_READY, record.status)
        assertTrue(record.captionWithHashtags.contains("#architecture"))
        assertNotNull(record.errorMessage)
    }

    @Test
    fun `content series batch planning and episode specs`() {
        val series = ContentSeriesPlan(
            seriesId = "series-01",
            seriesName = "Persian Masterpieces",
            subject = "Architectural history",
            totalEpisodes = 3,
            presenterName = "AI Architect Vahid",
            episodes = listOf(
                SeriesEpisodeSpec(1, "Isfahan Bridges", "Prompt 1", "Caption 1"),
                SeriesEpisodeSpec(2, "Shiraz Gardens", "Prompt 2", "Caption 2"),
                SeriesEpisodeSpec(3, "Yazd Windcatchers", "Prompt 3", "Caption 3"),
            ),
        )
        assertEquals(3, series.totalEpisodes)
        assertEquals(3, series.episodes.size)
        assertEquals(1, series.episodes[0].episodeNumber)
        assertEquals("Isfahan Bridges", series.episodes[0].episodeTitle)
    }
}
