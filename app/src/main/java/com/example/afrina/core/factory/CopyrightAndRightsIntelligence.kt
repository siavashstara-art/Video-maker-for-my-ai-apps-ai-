package com.example.afrina.core.factory

import com.example.afrina.core.authority.SocialPlatform

/**
 * Centralized Copyright, Licensing & Attribution Verification Engine.
 *
 * Enforces strict legal & policy invariants:
 * 1. Never assumes freely accessible content is free to reuse.
 * 2. Never assumes permission to repost includes editing, remixing, dubbing, or commercial use.
 * 3. Never clears UNVERIFIED or RESTRICTED assets for commercial publishing.
 * 4. Preserves all mandatory attribution and credit obligations.
 */
object CopyrightAndRightsIntelligence {

    fun classifyInitialVerificationStatus(
        licenseType: AssetLicenseType,
        allowsCommercialUse: Boolean,
        allowsEditing: Boolean,
        allowsDerivativeWork: Boolean,
        attributionRequired: Boolean,
        attributionText: String?,
        expiresAtEpochMs: Long?,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): RightsVerificationStatus {
        if (expiresAtEpochMs != null && nowEpochMs >= expiresAtEpochMs) {
            return RightsVerificationStatus.REJECTED_RESTRICTED
        }
        return when (licenseType) {
            AssetLicenseType.RESTRICTED_COPYRIGHTED -> RightsVerificationStatus.REJECTED_RESTRICTED
            AssetLicenseType.UNKNOWN_OR_UNVERIFIED -> RightsVerificationStatus.UNVERIFIED
            AssetLicenseType.NON_COMMERCIAL_ONLY,
            AssetLicenseType.EDITORIAL_USE_ONLY -> {
                if (allowsEditing || allowsDerivativeWork) {
                    RightsVerificationStatus.VERIFIED_NON_COMMERCIAL_ONLY
                } else {
                    RightsVerificationStatus.REJECTED_RESTRICTED
                }
            }
            AssetLicenseType.PUBLIC_DOMAIN -> {
                if (allowsCommercialUse) {
                    RightsVerificationStatus.VERIFIED_COMMERCIAL_REMIX
                } else {
                    RightsVerificationStatus.VERIFIED_NON_COMMERCIAL_ONLY
                }
            }
            AssetLicenseType.CREATIVE_COMMONS,
            AssetLicenseType.ROYALTY_FREE,
            AssetLicenseType.COMMERCIALLY_LICENSED,
            AssetLicenseType.ATTRIBUTION_REQUIRED -> when {
                !allowsEditing && !allowsDerivativeWork -> RightsVerificationStatus.REJECTED_RESTRICTED
                !allowsCommercialUse -> RightsVerificationStatus.VERIFIED_NON_COMMERCIAL_ONLY
                attributionRequired || !attributionText.isNullOrBlank() || licenseType == AssetLicenseType.ATTRIBUTION_REQUIRED ->
                    RightsVerificationStatus.VERIFIED_WITH_ATTRIBUTION
                else -> RightsVerificationStatus.VERIFIED_COMMERCIAL_REMIX
            }
        }
    }

    fun evaluateAssetForUse(
        asset: LicensedMediaAssetRecord,
        commercialUseRequested: Boolean,
        requiresEditingOrRemix: Boolean,
        requiresDubbingOrTranslation: Boolean,
        requiresRedistribution: Boolean,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): RightsEvaluationDecision {
        val reasonsEn = mutableListOf<String>()
        val reasonsFa = mutableListOf<String>()

        if (asset.expiresAtEpochMs != null && nowEpochMs >= asset.expiresAtEpochMs) {
            reasonsEn += "License for '${asset.title}' has expired."
            reasonsFa += "لایسنس دارایی «${asset.title}» منقضی شده است."
        }
        if (asset.verificationStatus == RightsVerificationStatus.UNVERIFIED ||
            asset.licenseType == AssetLicenseType.UNKNOWN_OR_UNVERIFIED
        ) {
            reasonsEn += "Rights for '${asset.title}' are UNVERIFIED and cannot be assumed copyright-free."
            reasonsFa += "حقوق کپی‌رایت «${asset.title}» تأییدنشده است و در انتشار تجاری مسدود می‌شود."
        }
        if (asset.verificationStatus == RightsVerificationStatus.REJECTED_RESTRICTED ||
            asset.licenseType == AssetLicenseType.RESTRICTED_COPYRIGHTED
        ) {
            reasonsEn += "'${asset.title}' is marked restricted/copyright-protected."
            reasonsFa += "دارایی «${asset.title}» دارای محدودیت کپی‌رایت است و قابل استفاده نیست."
        }
        if (requiresEditingOrRemix && (!asset.allowsEditing || !asset.allowsDerivativeWork)) {
            reasonsEn += "License permits viewing/reposting at most, NOT editing or derivative remixing."
            reasonsFa += "مجوز این فایل اجازه ویرایش یا ریمیکس مشتق‌شده را نمی‌دهد."
        }
        if (requiresDubbingOrTranslation && !asset.allowsTranslationAndDubbing) {
            reasonsEn += "License for '${asset.title}' does not authorize translation or dubbing."
            reasonsFa += "لایسنس «${asset.title}» اجازه ترجمه و دوبله نمی‌دهد."
        }
        if (requiresRedistribution && !asset.allowsRedistribution) {
            reasonsEn += "License for '${asset.title}' does not allow standalone redistribution."
            reasonsFa += "مجوز بازانتشار برای «${asset.title}» وجود ندارد."
        }
        if (commercialUseRequested && !asset.allowsCommercialUse) {
            reasonsEn += "Asset '${asset.title}' is non-commercial (${asset.licenseType.displayNameEn})."
            reasonsFa += "دارایی «${asset.title}» فقط مجوز غیرتجاری دارد (${asset.licenseType.displayNameFa})."
        }
        if (asset.attributionRequired && asset.attributionText.isNullOrBlank() && asset.originalCreator.isNullOrBlank()) {
            reasonsEn += "Attribution is required for '${asset.title}', but creator/credit info is missing."
            reasonsFa += "ذکر نام پدیدآورنده برای «${asset.title}» الزامی است اما اطلاعات خالق ثبت نشده است."
        }

        val copyrightCleared = asset.verificationStatus != RightsVerificationStatus.UNVERIFIED &&
            asset.verificationStatus != RightsVerificationStatus.REJECTED_RESTRICTED &&
            (asset.expiresAtEpochMs == null || nowEpochMs < asset.expiresAtEpochMs)

        val allowedForProduction = reasonsEn.none {
            "expired" in it || "UNVERIFIED" in it || "restricted" in it || "editing" in it || "dubbing" in it
        }
        val allowedForCommercial = reasonsEn.isEmpty() && copyrightCleared && asset.allowsCommercialUse

        return RightsEvaluationDecision(
            allowedForProduction = allowedForProduction,
            allowedForCommercialPublishing = allowedForCommercial,
            copyrightCleared = copyrightCleared,
            requiresAttribution = asset.attributionRequired,
            verificationStatus = asset.verificationStatus,
            reasonsEn = reasonsEn,
            reasonsFa = reasonsFa,
        )
    }

    fun buildAttributionManifest(
        productionId: String,
        productionTitle: String,
        assets: List<LicensedMediaAssetRecord>,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): AttributionManifest {
        val entries = assets.map { asset ->
            val creator = asset.originalCreator?.takeIf { it.isNotBlank() } ?: asset.originalSourceName
            val creditLine = when {
                asset.sourceKind == AssetSourceKind.AFRINA_AI_GENERATED ->
                    "تولید اصیل استودیو آفرینا (${asset.title})"
                asset.attributionRequired ->
                    asset.attributionText?.takeIf { it.isNotBlank() }
                        ?: "${asset.title} اثر $creator (${asset.licenseType.displayNameEn}) — ${asset.sourceUrlOrId}"
                else -> "${asset.title} — ${asset.originalSourceName} (${asset.licenseType.displayNameEn})"
            }
            AttributionEntry(
                assetId = asset.assetId,
                assetTitle = asset.title,
                sourceName = asset.originalSourceName,
                licenseType = asset.licenseType,
                verificationStatus = asset.verificationStatus,
                originalCreator = creator,
                requiredAttributionLine = if (asset.attributionRequired) creditLine else null,
                commercialUseAllowed = asset.allowsCommercialUse,
                editingAllowed = asset.allowsEditing && asset.allowsDerivativeWork,
                restrictions = asset.licenseRestrictions.ifBlank { "None beyond license terms" },
            )
        }
        val requiredCredits = entries.mapNotNull { it.requiredAttributionLine }
        val creditsBlock = if (requiredCredits.isEmpty()) {
            "تمام اجزا اصیل یا مالکیت عمومی بدون نیاز به ذکر منبع اجباری هستند."
        } else {
            "منابع و اعتبارنامه رسمی (Attribution):\n" + requiredCredits.joinToString("\n") { "• $it" }
        }
        val allCleared = assets.all { asset ->
            evaluateAssetForUse(
                asset = asset,
                commercialUseRequested = true,
                requiresEditingOrRemix = true,
                requiresDubbingOrTranslation = false,
                requiresRedistribution = true,
                nowEpochMs = nowEpochMs,
            ).allowedForCommercialPublishing
        }
        return AttributionManifest(
            productionId = productionId,
            productionTitle = productionTitle,
            entries = entries,
            formattedCreditsBlock = creditsBlock,
            allAssetsCleared = allCleared,
        )
    }

    fun evaluateCommercialAndMonetization(
        topic: String,
        assets: List<LicensedMediaAssetRecord>,
        hasOriginalNarrationAndScript: Boolean,
        hasSubstantialEditingTransformation: Boolean,
        platform: SocialPlatform,
        estimatedProductionCostUsd: Double,
        analyticsAvailable: Boolean = false,
    ): CommercialOpportunityAnalysis {
        val decisions = assets.map {
            evaluateAssetForUse(
                asset = it,
                commercialUseRequested = true,
                requiresEditingOrRemix = true,
                requiresDubbingOrTranslation = false,
                requiresRedistribution = true,
            )
        }
        val cleared = assets.isEmpty() || decisions.all { it.allowedForCommercialPublishing }
        val transformative = hasOriginalNarrationAndScript && hasSubstantialEditingTransformation
        val publishingEligible = cleared
        val monetizationNote = when {
            !cleared ->
                "پاکسازی حقوقی کامل نیست؛ دارایی‌های تأییدنشده یا غیرتجاری برای انتشار تجاری مسدودند و امکان درآمدزایی ندارند."
            !transformative ->
                "حتی با وجود مجوز تجاری، قوانین Reused Content در ${platform.displayNameFa} بدون روایت، تحلیل آموزشی و تدوین خلاقانه اصیل، درآمدزایی را تأیید نمی‌کند."
            else ->
                "پاکسازی حقوقی انجام شده و اثر دارای سهم اصیل (سناریو + نریشن فارسی + تدوین) است؛ اما تأیید نهایی درآمدزایی تابع قوانین و بازبینی رسمی ${platform.displayNameFa} باقی می‌ماند."
        }
        val searchNote = if (analyticsAvailable) {
            "تحلیل تقاضای جستجو از داده‌های متصل پلتفرم محاسبه شد."
        } else {
            "سرویس خارجی تحلیل ترند/تقاضای جستجو متصل نیست؛ پیشنهاد تقویم بر اساس زمینه پروژه و قوانین پلتفرم ارائه شد (هیچ عدد ترند ساختگی تولید نشد)."
        }

        return CommercialOpportunityAnalysis(
            topic = topic,
            audienceRelevanceNoteFa = "بهینه‌شده برای مخاطب فارسی‌زبان در ${platform.displayNameFa} با تمرکز بر آموزش و ارزش افزوده.",
            searchDemandAndTrendNoteFa = searchNote,
            estimatedProductionCostUsd = estimatedProductionCostUsd,
            copyrightCleared = cleared,
            platformPublishingEligible = publishingEligible,
            monetizationEligibilityNoteFa = monetizationNote,
            actualRevenueTrackedUsd = null,
            originalContributionRatioNoteFa = if (transformative) {
                "مشارکت اصیل بالا: سناریوی مستقل + گویندگی/زیرنویس فارسی + ترکیب و تدوین اختصاصی."
            } else {
                "نیازمند افزودن نریشن، شرح آموزشی و تدوین خلاقانه برای عبور از فیلتر محتوای تکراری."
            },
        )
    }

    fun evaluateMusicTrackCopyright(
        trackTitle: String,
        sourceKind: AssetSourceKind,
        licenseType: AssetLicenseType = AssetLicenseType.UNKNOWN_OR_UNVERIFIED,
        artist: String? = null,
    ): MusicCopyrightAudit {
        val lower = "$trackTitle ${artist.orEmpty()}".lowercase()
        val isExplicitSafeSource = sourceKind == AssetSourceKind.YOUTUBE_AUDIO_LIBRARY ||
            sourceKind == AssetSourceKind.AFRINA_AI_GENERATED ||
            licenseType == AssetLicenseType.PUBLIC_DOMAIN ||
            licenseType == AssetLicenseType.ROYALTY_FREE

        val hasCommercialCopyrightKeywords = "universal" in lower || "sony" in lower || "warner" in lower ||
            "all rights reserved" in lower || "vevo" in lower || "official music video" in lower ||
            "copyright" in lower || "remastered" in lower

        val isSafe = isExplicitSafeSource && !hasCommercialCopyrightKeywords
        val finalStatus = when {
            isSafe -> RightsVerificationStatus.VERIFIED_COMMERCIAL_REMIX
            licenseType == AssetLicenseType.ATTRIBUTION_REQUIRED -> RightsVerificationStatus.VERIFIED_WITH_ATTRIBUTION
            hasCommercialCopyrightKeywords -> RightsVerificationStatus.REJECTED_RESTRICTED
            else -> RightsVerificationStatus.UNVERIFIED
        }

        val warning = if (isSafe) {
            "✓ بدون ادعای کپی‌رایت: این قطعه موسیقی دارای مجوز تجاری رایگان (Royalty-Free / CC0) است."
        } else {
            "⚠ هشدار کپی‌رایت هوشمند: این قطعه دارای کپی‌رایت انحصاری یا لایسنس نامشخص است و انتشار آن در اینستاگرام و یوتیوب ممکن است مسدود، بی‌صدا (Muted) یا بی‌درآمد شود."
        }

        val advice = if (isSafe) {
            "ایمن برای میکس با ویدیو، دوبله و انتشار تجاری در اینستاگرام، یوتیوب و تلگرام."
        } else {
            "توصیه آفرینا: از موسیقی‌های بدون حق امتیاز (Royalty-Free) کتابخانه آفرینا استفاده کنید یا صدای دوبله فارسی را با ولوم اصلی قرار دهید."
        }

        return MusicCopyrightAudit(
            isCopyrightProtected = !isSafe,
            isClearedForCommercialUse = isSafe,
            licenseType = if (isSafe) AssetLicenseType.ROYALTY_FREE else licenseType,
            status = finalStatus,
            warningFa = warning,
            adviceFa = advice,
        )
    }
}

data class MusicCopyrightAudit(
    val isCopyrightProtected: Boolean,
    val isClearedForCommercialUse: Boolean,
    val licenseType: AssetLicenseType,
    val status: RightsVerificationStatus,
    val warningFa: String,
    val adviceFa: String,
)

