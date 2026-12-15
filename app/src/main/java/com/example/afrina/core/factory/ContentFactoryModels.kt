package com.example.afrina.core.factory

import com.example.afrina.core.authority.SocialPlatform
import com.example.afrina.core.social.PublishingMode
import com.example.afrina.core.video.VideoOrientation

enum class ProductionMode(
    val displayNameEn: String,
    val displayNameFa: String,
) {
    PURE_AI_GENERATION("Pure AI Generation", "تولید تماماً هوش مصنوعی"),
    LICENSED_MEDIA_REMIX("Licensed Media Remix", "ریمیکس و تدوین رسانه مجاز"),
    HYBRID_PRODUCTION("Hybrid AI + Licensed Production", "تولید ترکیبی (رسانه مجاز + هوش مصنوعی)"),
}

enum class ContentDeliverableType(
    val displayNameEn: String,
    val displayNameFa: String,
    val defaultPlatform: SocialPlatform,
    val orientation: VideoOrientation,
    val defaultDurationSeconds: Int,
    val formatLabel: String,
) {
    REEL(
        displayNameEn = "Instagram Reel (9:16)",
        displayNameFa = "ریلز اینستاگرام (۹:۱۶)",
        defaultPlatform = SocialPlatform.INSTAGRAM,
        orientation = VideoOrientation.PORTRAIT_720P,
        defaultDurationSeconds = 30,
        formatLabel = "Reels 9:16",
    ),
    STORY(
        displayNameEn = "Story (9:16 • 15s)",
        displayNameFa = "استوری (۹:۱۶ • ۱۵ ثانیه)",
        defaultPlatform = SocialPlatform.INSTAGRAM,
        orientation = VideoOrientation.PORTRAIT_720P,
        defaultDurationSeconds = 15,
        formatLabel = "Story 9:16",
    ),
    YOUTUBE_SHORT(
        displayNameEn = "YouTube Short (9:16)",
        displayNameFa = "یوتیوب شورتس (۹:۱۶)",
        defaultPlatform = SocialPlatform.YOUTUBE,
        orientation = VideoOrientation.PORTRAIT_720P,
        defaultDurationSeconds = 45,
        formatLabel = "YouTube Shorts 9:16",
    ),
    YOUTUBE_LONG(
        displayNameEn = "YouTube Video (16:9)",
        displayNameFa = "ویدیوی یوتیوب (۱۶:۹)",
        defaultPlatform = SocialPlatform.YOUTUBE,
        orientation = VideoOrientation.LANDSCAPE_720P,
        defaultDurationSeconds = 120,
        formatLabel = "YouTube 16:9",
    ),
    TELEGRAM_POST(
        displayNameEn = "Telegram Video / Post",
        displayNameFa = "پست یا ویدیوی تلگرام",
        defaultPlatform = SocialPlatform.TELEGRAM,
        orientation = VideoOrientation.PORTRAIT_720P,
        defaultDurationSeconds = 30,
        formatLabel = "Telegram Media Post",
    ),
}

data class VoiceTextContentCommand(
    val rawCommand: String,
    val topic: String,
    val deliverableType: ContentDeliverableType,
    val targetPlatform: SocialPlatform,
    val productionMode: ProductionMode,
    val targetDurationSeconds: Int,
    val toneDial: Float,
    val isVoiceInput: Boolean = false,
)

enum class AssetMediaKind {
    VIDEO,
    IMAGE,
    AUDIO,
    DOCUMENT,
}

enum class AssetSourceKind {
    AFRINA_AI_GENERATED,
    WIKIMEDIA_COMMONS,
    INTERNET_ARCHIVE,
    PIXABAY,
    YOUTUBE_AUDIO_LIBRARY,
    USER_AUTHORIZED_LOCAL,
    USER_AUTHORIZED_LINK,
}

enum class AssetLicenseType(
    val displayNameEn: String,
    val displayNameFa: String,
) {
    PUBLIC_DOMAIN("Public Domain (CC0/PD)", "مالکیت عمومی (Public Domain)"),
    CREATIVE_COMMONS("Creative Commons", "کریتیو کامنز (Creative Commons)"),
    ROYALTY_FREE("Royalty-Free Commercial", "بدون حق امتیاز تجاری (Royalty-Free)"),
    COMMERCIALLY_LICENSED("Commercially Licensed", "دارای لایسنس تجاری خریداری‌شده"),
    EDITORIAL_USE_ONLY("Editorial Use Only", "فقط استفاده خبری/تحریریه"),
    ATTRIBUTION_REQUIRED("Attribution Required", "نیازمند ذکر منبع و پدیدآورنده"),
    NON_COMMERCIAL_ONLY("Non-Commercial Only", "فقط استفاده غیرتجاری (NC)"),
    UNKNOWN_OR_UNVERIFIED("Unknown / Unverified Rights", "وضعیت کپی‌رایت نامشخص/تأییدنشده"),
    RESTRICTED_COPYRIGHTED("Restricted / All Rights Reserved", "محدود و دارای کپی‌رایت کامل"),
}

enum class RightsVerificationStatus(
    val displayNameEn: String,
    val displayNameFa: String,
) {
    VERIFIED_COMMERCIAL_REMIX("Cleared for Commercial Remix", "تأییدشده برای تدوین و استفاده تجاری"),
    VERIFIED_WITH_ATTRIBUTION("Cleared with Required Attribution", "تأییدشده با شرط ذکر منبع"),
    VERIFIED_NON_COMMERCIAL_ONLY("Cleared Non-Commercial Only", "تأییدشده فقط برای مصرف غیرتجاری"),
    UNVERIFIED("Unverified (Blocked from Commercial Publish)", "تأییدنشده (مسدود در انتشار تجاری)"),
    REJECTED_RESTRICTED("Rejected (Copyright/Terms Restricted)", "ردشده به دلیل محدودیت حقوقی/کپی‌رایت"),
}

data class LicensedMediaAssetRecord(
    val assetId: String,
    val ownerTenantId: String,
    val title: String,
    val mediaKind: AssetMediaKind,
    val sourceKind: AssetSourceKind,
    val originalSourceName: String,
    val originalCreator: String?,
    val sourceUrlOrId: String,
    val localOrStreamRef: String?,
    val durationMs: Long? = null,
    val licenseType: AssetLicenseType,
    val licenseEvidence: String,
    val allowsCommercialUse: Boolean,
    val allowsEditing: Boolean,
    val allowsDerivativeWork: Boolean,
    val allowsRedistribution: Boolean,
    val allowsTranslationAndDubbing: Boolean,
    val attributionRequired: Boolean,
    val attributionText: String? = null,
    val licenseRestrictions: String = "",
    val expiresAtEpochMs: Long? = null,
    val verificationStatus: RightsVerificationStatus,
    val createdAtEpochMs: Long,
)

data class RightsEvaluationDecision(
    val allowedForProduction: Boolean,
    val allowedForCommercialPublishing: Boolean,
    val copyrightCleared: Boolean,
    val requiresAttribution: Boolean,
    val verificationStatus: RightsVerificationStatus,
    val reasonsEn: List<String>,
    val reasonsFa: List<String>,
)

enum class SubtitleFormat {
    SRT,
    WEBVTT,
}

data class SubtitleCueEntry(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speakerLabel: String? = null,
)

data class SourceAnalysisSummary(
    val assetId: String,
    val extractedFacts: List<String>,
    val detectedTopics: List<String>,
    val narrativeHooks: List<String>,
    val candidateClipWindowsMs: List<LongRange>,
    val attributionCredit: String?,
    val summaryFa: String,
)

data class SceneSegmentSpec(
    val sceneIndex: Int,
    val sceneTitle: String,
    val narrationLineFa: String,
    val visualDirection: String,
    val soundDirection: String,
    val durationMs: Long,
    val sourceAssetId: String?,
    val sourceClipStartMs: Long = 0L,
    val sourceClipEndMs: Long = durationMs,
    val requiresAiGeneration: Boolean,
)

data class PlatformAdaptationSpec(
    val platform: SocialPlatform,
    val formatLabel: String, // e.g. Reels (9:16), Shorts (9:16), Long-Form (16:9), Telegram Video Post
    val recommendedOrientation: VideoOrientation,
    val maxDurationSeconds: Int,
    val title: String,
    val captionOrDescription: String,
    val hashtags: List<String>,
    val includesRequiredCredits: Boolean,
)

data class OriginalScriptAndStoryboard(
    val originalTitle: String,
    val contentConcept: String,
    val centralMessage: String,
    val targetAudience: String,
    val fullScriptFa: String,
    val narrationFa: String,
    val musicAndSoundDirection: String,
    val callToActionFa: String,
    val scenes: List<SceneSegmentSpec>,
    val platformAdaptations: Map<SocialPlatform, PlatformAdaptationSpec>,
    val revisionCount: Int = 0,
)

data class AudioMixSummary(
    val narrationIncluded: Boolean,
    val backgroundMusicAssetId: String?,
    val backgroundMusicVolume: Float,
    val narrationVolume: Float,
    val fadeInMs: Long,
    val fadeOutMs: Long,
    val masteringStatusNoteFa: String,
    val masteringStatusNoteEn: String,
    val preservedAudioRightsNote: String,
)

data class DubbingAndLocalizationOutput(
    val sourceLanguageCode: String,
    val targetLanguageCode: String = "fa",
    val extractedSourceTranscript: String,
    val persianTranslation: String,
    val subtitleSrt: String,
    val subtitleWebVtt: String,
    val subtitleCues: List<SubtitleCueEntry>,
    val dubbingExecutionStatus: String, // DUBBING_SYNTHESIZED, SUBTITLES_READY_DUBBING_DEPENDENCY_MISSING
    val dubbingVoiceDescription: String,
    val licensedNarrationOnly: Boolean = true,
)

data class AttributionEntry(
    val assetId: String,
    val assetTitle: String,
    val sourceName: String,
    val licenseType: AssetLicenseType,
    val verificationStatus: RightsVerificationStatus,
    val originalCreator: String,
    val requiredAttributionLine: String?,
    val commercialUseAllowed: Boolean,
    val editingAllowed: Boolean,
    val restrictions: String,
)

data class AttributionManifest(
    val productionId: String,
    val productionTitle: String,
    val entries: List<AttributionEntry>,
    val formattedCreditsBlock: String,
    val allAssetsCleared: Boolean,
)

data class CommercialOpportunityAnalysis(
    val topic: String,
    val audienceRelevanceNoteFa: String,
    val searchDemandAndTrendNoteFa: String,
    val estimatedProductionCostUsd: Double,
    val copyrightCleared: Boolean,
    val platformPublishingEligible: Boolean,
    val monetizationEligibilityNoteFa: String,
    val actualRevenueTrackedUsd: Double? = null,
    val originalContributionRatioNoteFa: String,
)

enum class FactoryJobStatus(
    val displayNameEn: String,
    val displayNameFa: String,
) {
    QUEUED("Queued", "در صف"),
    RUNNING("In Production", "در حال تولید"),
    AWAITING_APPROVAL("Awaiting Founder Approval", "در انتظار تأیید بنیان‌گذار"),
    PAUSED_EMERGENCY("Paused by Emergency Control", "متوقف‌شده با کنترل اضطراری"),
    CANCELLED("Cancelled", "لغوشده"),
    COMPLETED("Completed & Ready", "تکمیل و آماده"),
    FAILED("Failed / Rights Blocked", "ناموفق / مسدودیت حقوقی");

    val isTerminal: Boolean
        get() = this == COMPLETED || this == CANCELLED || this == FAILED
}

enum class FactoryPipelineStage(
    val displayNameFa: String,
    val displayNameEn: String,
) {
    DISCOVERY("جستجو و ورود منابع", "Asset Discovery"),
    RIGHTS_CHECK("راستی‌آزمایی کپی‌رایت", "Rights Verification"),
    ANALYSIS_AND_SCRIPT("تحلیل و نگارش سناریوی اصیل", "Analysis & Script"),
    ASSET_SYNTHESIS("تولید و ترکیب رسانه‌ها", "Media Synthesis"),
    SUBTITLES_AND_DUBBING("زیرنویس فارسی و دوبله", "Subtitles & Dubbing"),
    EDITING_AND_COMPOSITION("تدوین، صداگذاری و خروجی", "Editing & Export"),
    APPROVAL_AND_ATTRIBUTION("تأیید و گزارش اعتبارنامه", "Approval & Attribution"),
    SOCIAL_STAGING("آماده‌سازی انتشار در شبکه‌ها", "Social Hub Staging"),
}

data class ContentFactoryJob(
    val jobId: String,
    val ownerTenantId: String,
    val title: String,
    val userPrompt: String,
    val targetPlatform: SocialPlatform,
    val deliverableType: ContentDeliverableType = ContentDeliverableType.REEL,
    val productionMode: ProductionMode,
    val publishingMode: PublishingMode,
    val currentStage: FactoryPipelineStage,
    val status: FactoryJobStatus,
    val scriptGenerationOrigin: String = "LOCAL_STRUCTURED_TEMPLATE",
    val selectedAssetIds: List<String>,
    val scriptPlan: OriginalScriptAndStoryboard? = null,
    val localization: DubbingAndLocalizationOutput? = null,
    val audioMixSummary: AudioMixSummary? = null,
    val attributionManifest: AttributionManifest? = null,
    val commercialAnalysis: CommercialOpportunityAnalysis? = null,
    val linkedVideoJobId: String? = null,
    val linkedImageJobIds: List<String> = emptyList(),
    val linkedSocialContentId: String? = null,
    val scheduledAtEpochMs: Long? = null,
    val approvedByActorId: String? = null,
    val errorMessage: String? = null,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)
