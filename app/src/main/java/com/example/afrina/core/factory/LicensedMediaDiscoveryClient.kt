package com.example.afrina.core.factory

import com.example.afrina.core.authority.UapsSecretRedactor
import com.example.afrina.core.domain.VaultTransportSecretProvider
import com.example.afrina.core.network.SecureHttpClientFactory
import com.squareup.moshi.Json
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import java.util.UUID

// --- Wikimedia Commons API DTOs ---
data class WikimediaQueryEnvelopeDto(
    val query: WikimediaSearchContainerDto? = null,
)

data class WikimediaSearchContainerDto(
    val search: List<WikimediaSearchHitDto> = emptyList(),
)

data class WikimediaSearchHitDto(
    val pageid: Long? = null,
    val title: String,
    val snippet: String? = null,
)

interface WikimediaCommonsApiService {
    @GET("w/api.php")
    suspend fun searchMedia(
        @Query("action") action: String = "query",
        @Query("list") list: String = "search",
        @Query("srsearch") query: String,
        @Query("srnamespace") namespace: Int = 6,
        @Query("srlimit") limit: Int = 8,
        @Query("format") format: String = "json",
    ): Response<WikimediaQueryEnvelopeDto>
}

// --- Internet Archive Advanced Search API DTOs ---
data class InternetArchiveSearchEnvelopeDto(
    val response: InternetArchiveResponseDto? = null,
)

data class InternetArchiveResponseDto(
    val docs: List<InternetArchiveDocDto> = emptyList(),
)

data class InternetArchiveDocDto(
    val identifier: String,
    val title: String? = null,
    val creator: Any? = null,
    val mediatype: String? = null,
    val licenseurl: String? = null,
)

interface InternetArchiveApiService {
    @GET("advancedsearch.php")
    suspend fun searchPublicDomain(
        @Query("q") query: String,
        @Query("fl[]") fields: List<String> = listOf("identifier", "title", "creator", "mediatype", "licenseurl"),
        @Query("rows") rows: Int = 8,
        @Query("page") page: Int = 1,
        @Query("output") output: String = "json",
    ): Response<InternetArchiveSearchEnvelopeDto>
}

// --- Pixabay API DTOs ---
data class PixabaySearchResponseDto(
    val totalHits: Int = 0,
    val hits: List<PixabayHitDto> = emptyList(),
)

data class PixabayHitDto(
    val id: Long,
    val pageURL: String? = null,
    val tags: String? = null,
    val user: String? = null,
    @Json(name = "webformatURL") val webformatUrl: String? = null,
    @Json(name = "largeImageURL") val largeImageUrl: String? = null,
)

interface PixabayApiService {
    @GET("api/")
    suspend fun searchImages(
        @Query("key") apiKey: String,
        @Query("q") query: String,
        @Query("per_page") perPage: Int = 8,
        @Query("safesearch") safeSearch: Boolean = true,
    ): Response<PixabaySearchResponseDto>
}

data class MediaDiscoveryBatchResult(
    val source: AssetSourceKind,
    val assets: List<LicensedMediaAssetRecord>,
    val statusNoteFa: String,
    val statusNoteEn: String,
)

/**
 * Real REST discovery client for licensed & public-domain media repositories:
 * - Wikimedia Commons (File namespace)
 * - Internet Archive (with explicit licenseurl validation — never blindly marks missing licenses cleared)
 * - Pixabay (when API key is stored in Keystore Vault under [PIXABAY_VAULT_ALIAS])
 * - User-authorized local files / explicit-license links
 */
class LicensedMediaDiscoveryClient(
    private val vaultSecretProvider: VaultTransportSecretProvider? = null,
    wikimediaBaseUrl: String = DEFAULT_WIKIMEDIA_BASE_URL,
    internetArchiveBaseUrl: String = DEFAULT_IA_BASE_URL,
    pixabayBaseUrl: String = DEFAULT_PIXABAY_BASE_URL,
    okHttpClient: OkHttpClient = SecureHttpClientFactory.createClient(enableBodyLogs = false),
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val wikimediaApi: WikimediaCommonsApiService by lazy {
        Retrofit.Builder()
            .baseUrl(wikimediaBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(WikimediaCommonsApiService::class.java)
    }

    private val iaApi: InternetArchiveApiService by lazy {
        Retrofit.Builder()
            .baseUrl(internetArchiveBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(InternetArchiveApiService::class.java)
    }

    private val pixabayApi: PixabayApiService by lazy {
        Retrofit.Builder()
            .baseUrl(pixabayBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(PixabayApiService::class.java)
    }

    suspend fun searchWikimediaCommons(
        tenantId: String,
        query: String,
    ): MediaDiscoveryBatchResult {
        if (query.isBlank()) {
            return MediaDiscoveryBatchResult(
                source = AssetSourceKind.WIKIMEDIA_COMMONS,
                assets = emptyList(),
                statusNoteFa = "عبارت جستجو خالی است.",
                statusNoteEn = "Search query is empty.",
            )
        }
        return runCatching {
            val resp = wikimediaApi.searchMedia(query = query.trim())
            if (!resp.isSuccessful) {
                return MediaDiscoveryBatchResult(
                    source = AssetSourceKind.WIKIMEDIA_COMMONS,
                    assets = emptyList(),
                    statusNoteFa = "خطا در اتصال به Wikimedia Commons (HTTP ${resp.code()}).",
                    statusNoteEn = "Wikimedia Commons HTTP ${resp.code()}.",
                )
            }
            val now = clockEpochMs()
            val hits = resp.body()?.query?.search.orEmpty()
            val mapped = hits.map { hit ->
                val safeTitle = hit.title.removePrefix("File:")
                val snippetLower = hit.snippet.orEmpty().lowercase()
                val explicitCcBySa = "cc-by-sa" in snippetLower || "creative commons" in snippetLower
                val explicitPd = "public domain" in snippetLower || "cc0" in snippetLower
                val licenseType = when {
                    explicitPd -> AssetLicenseType.PUBLIC_DOMAIN
                    explicitCcBySa -> AssetLicenseType.CREATIVE_COMMONS
                    else -> AssetLicenseType.UNKNOWN_OR_UNVERIFIED
                }
                val verification = CopyrightAndRightsIntelligence.classifyInitialVerificationStatus(
                    licenseType = licenseType,
                    allowsCommercialUse = explicitPd || explicitCcBySa,
                    allowsEditing = explicitPd || explicitCcBySa,
                    allowsDerivativeWork = explicitPd || explicitCcBySa,
                    attributionRequired = explicitCcBySa,
                    attributionText = if (explicitCcBySa) "$safeTitle — Wikimedia Commons (Attribution Required)" else null,
                    expiresAtEpochMs = null,
                    nowEpochMs = now,
                )
                LicensedMediaAssetRecord(
                    assetId = "wiki-${hit.pageid ?: UUID.randomUUID().toString().take(8)}",
                    ownerTenantId = tenantId,
                    title = safeTitle,
                    mediaKind = inferKindFromFilename(safeTitle),
                    sourceKind = AssetSourceKind.WIKIMEDIA_COMMONS,
                    originalSourceName = "Wikimedia Commons",
                    originalCreator = "Wikimedia Contributor",
                    sourceUrlOrId = "https://commons.wikimedia.org/wiki/${hit.title.replace(" ", "_")}",
                    localOrStreamRef = null,
                    licenseType = licenseType,
                    licenseEvidence = hit.snippet?.replace(Regex("<[^>]*>"), "")?.take(180)
                        ?: "Wikimedia search result; verify exact file page license before commercial release.",
                    allowsCommercialUse = explicitPd || explicitCcBySa,
                    allowsEditing = explicitPd || explicitCcBySa,
                    allowsDerivativeWork = explicitPd || explicitCcBySa,
                    allowsRedistribution = explicitPd || explicitCcBySa,
                    allowsTranslationAndDubbing = explicitPd || explicitCcBySa,
                    attributionRequired = explicitCcBySa,
                    attributionText = if (explicitCcBySa) "$safeTitle — Wikimedia Commons" else null,
                    verificationStatus = verification,
                    createdAtEpochMs = now,
                )
            }
            MediaDiscoveryBatchResult(
                source = AssetSourceKind.WIKIMEDIA_COMMONS,
                assets = mapped,
                statusNoteFa = "${mapped.size} نتیجه از Wikimedia Commons دریافت شد (فایل‌های بدون شواهد لایسنس به‌عنوان تأییدنشده علامت خوردند).",
                statusNoteEn = "Fetched ${mapped.size} results from Wikimedia Commons.",
            )
        }.getOrElse { err ->
            MediaDiscoveryBatchResult(
                source = AssetSourceKind.WIKIMEDIA_COMMONS,
                assets = emptyList(),
                statusNoteFa = "خطا در جستجوی Wikimedia: ${UapsSecretRedactor.redact(err.message ?: "network error")}",
                statusNoteEn = UapsSecretRedactor.redact(err.message ?: "Wikimedia network error"),
            )
        }
    }

    suspend fun searchInternetArchive(
        tenantId: String,
        query: String,
    ): MediaDiscoveryBatchResult {
        if (query.isBlank()) {
            return MediaDiscoveryBatchResult(
                source = AssetSourceKind.INTERNET_ARCHIVE,
                assets = emptyList(),
                statusNoteFa = "عبارت جستجو خالی است.",
                statusNoteEn = "Query is empty.",
            )
        }
        return runCatching {
            val resp = iaApi.searchPublicDomain(query = query.trim())
            if (!resp.isSuccessful) {
                return MediaDiscoveryBatchResult(
                    source = AssetSourceKind.INTERNET_ARCHIVE,
                    assets = emptyList(),
                    statusNoteFa = "خطا در اتصال به Internet Archive (HTTP ${resp.code()}).",
                    statusNoteEn = "Internet Archive HTTP ${resp.code()}.",
                )
            }
            val now = clockEpochMs()
            val docs = resp.body()?.response?.docs.orEmpty()
            val mapped = docs.map { doc ->
                val licenseUrl = doc.licenseurl.orEmpty().lowercase()
                val isPd = "publicdomain" in licenseUrl || "zero/1.0" in licenseUrl
                val isCcBy = "creativecommons.org/licenses/by" in licenseUrl && "nc" !in licenseUrl && "nd" !in licenseUrl
                val isNc = "nc" in licenseUrl
                val licenseType = when {
                    isPd -> AssetLicenseType.PUBLIC_DOMAIN
                    isCcBy -> AssetLicenseType.CREATIVE_COMMONS
                    isNc -> AssetLicenseType.NON_COMMERCIAL_ONLY
                    else -> AssetLicenseType.UNKNOWN_OR_UNVERIFIED
                }
                val creatorStr = when (val c = doc.creator) {
                    is String -> c
                    is List<*> -> c.firstOrNull()?.toString()
                    else -> null
                }
                val canEdit = isPd || isCcBy || isNc
                val verification = CopyrightAndRightsIntelligence.classifyInitialVerificationStatus(
                    licenseType = licenseType,
                    allowsCommercialUse = isPd || isCcBy,
                    allowsEditing = canEdit,
                    allowsDerivativeWork = canEdit,
                    attributionRequired = isCcBy,
                    attributionText = if (isCcBy) "${doc.title ?: doc.identifier} اثر ${creatorStr ?: "IA"} — archive.org/details/${doc.identifier}" else null,
                    expiresAtEpochMs = null,
                    nowEpochMs = now,
                )
                LicensedMediaAssetRecord(
                    assetId = "ia-${doc.identifier.take(24)}",
                    ownerTenantId = tenantId,
                    title = doc.title?.takeIf { it.isNotBlank() } ?: doc.identifier,
                    mediaKind = when (doc.mediatype?.lowercase()) {
                        "movies" -> AssetMediaKind.VIDEO
                        "audio", "etree" -> AssetMediaKind.AUDIO
                        "image" -> AssetMediaKind.IMAGE
                        else -> AssetMediaKind.DOCUMENT
                    },
                    sourceKind = AssetSourceKind.INTERNET_ARCHIVE,
                    originalSourceName = "Internet Archive",
                    originalCreator = creatorStr,
                    sourceUrlOrId = "https://archive.org/details/${doc.identifier}",
                    localOrStreamRef = null,
                    licenseType = licenseType,
                    licenseEvidence = doc.licenseurl?.takeIf { it.isNotBlank() } ?: "No machine-readable licenseurl reported",
                    allowsCommercialUse = isPd || isCcBy,
                    allowsEditing = canEdit,
                    allowsDerivativeWork = canEdit,
                    allowsRedistribution = isPd || isCcBy,
                    allowsTranslationAndDubbing = canEdit,
                    attributionRequired = isCcBy,
                    attributionText = if (isCcBy) "${doc.title ?: doc.identifier} — ${creatorStr ?: "Internet Archive"}" else null,
                    verificationStatus = verification,
                    createdAtEpochMs = now,
                )
            }
            MediaDiscoveryBatchResult(
                source = AssetSourceKind.INTERNET_ARCHIVE,
                assets = mapped,
                statusNoteFa = "${mapped.size} منبع از Internet Archive با بررسی licenseurl دریافت شد.",
                statusNoteEn = "Fetched ${mapped.size} items from Internet Archive.",
            )
        }.getOrElse { err ->
            MediaDiscoveryBatchResult(
                source = AssetSourceKind.INTERNET_ARCHIVE,
                assets = emptyList(),
                statusNoteFa = "خطا در جستجوی Internet Archive: ${UapsSecretRedactor.redact(err.message ?: "network error")}",
                statusNoteEn = UapsSecretRedactor.redact(err.message ?: "Internet Archive error"),
            )
        }
    }

    suspend fun searchPixabay(
        tenantId: String,
        query: String,
    ): MediaDiscoveryBatchResult {
        val apiKey = vaultSecretProvider?.readCredentialForAuthorizedTransport(PIXABAY_VAULT_ALIAS)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return MediaDiscoveryBatchResult(
                source = AssetSourceKind.PIXABAY,
                assets = emptyList(),
                statusNoteFa = "کلید API پیکسابی (pixabay_api_key) در گاوصندوق ثبت نشده است.",
                statusNoteEn = "Pixabay API key is not configured in encrypted Keystore vault.",
            )
        if (query.isBlank()) {
            return MediaDiscoveryBatchResult(
                source = AssetSourceKind.PIXABAY,
                assets = emptyList(),
                statusNoteFa = "عبارت جستجو خالی است.",
                statusNoteEn = "Query is empty.",
            )
        }
        return runCatching {
            val resp = pixabayApi.searchImages(apiKey = apiKey, query = query.trim())
            if (!resp.isSuccessful) {
                return MediaDiscoveryBatchResult(
                    source = AssetSourceKind.PIXABAY,
                    assets = emptyList(),
                    statusNoteFa = "خطای Pixabay API (HTTP ${resp.code()}).",
                    statusNoteEn = "Pixabay API HTTP ${resp.code()}.",
                )
            }
            val now = clockEpochMs()
            val hits = resp.body()?.hits.orEmpty()
            val mapped = hits.map { hit ->
                val creator = hit.user?.takeIf { it.isNotBlank() } ?: "Pixabay Contributor"
                LicensedMediaAssetRecord(
                    assetId = "px-${hit.id}",
                    ownerTenantId = tenantId,
                    title = hit.tags?.split(",")?.firstOrNull()?.trim()?.ifBlank { "Pixabay #${hit.id}" } ?: "Pixabay #${hit.id}",
                    mediaKind = AssetMediaKind.IMAGE,
                    sourceKind = AssetSourceKind.PIXABAY,
                    originalSourceName = "Pixabay Content License",
                    originalCreator = creator,
                    sourceUrlOrId = hit.pageURL ?: "https://pixabay.com/photos/${hit.id}",
                    localOrStreamRef = hit.largeImageUrl ?: hit.webformatUrl,
                    licenseType = AssetLicenseType.ROYALTY_FREE,
                    licenseEvidence = "Pixabay Content License (commercial remix allowed; no standalone resale)",
                    allowsCommercialUse = true,
                    allowsEditing = true,
                    allowsDerivativeWork = true,
                    allowsRedistribution = true,
                    allowsTranslationAndDubbing = true,
                    attributionRequired = false,
                    attributionText = "Image by $creator via Pixabay",
                    licenseRestrictions = "Cannot redistribute unmodified asset as standalone stock",
                    verificationStatus = RightsVerificationStatus.VERIFIED_COMMERCIAL_REMIX,
                    createdAtEpochMs = now,
                )
            }
            MediaDiscoveryBatchResult(
                source = AssetSourceKind.PIXABAY,
                assets = mapped,
                statusNoteFa = "${mapped.size} تصویر مجاز تجاری از Pixabay یافت شد.",
                statusNoteEn = "Fetched ${mapped.size} commercially cleared Pixabay assets.",
            )
        }.getOrElse { err ->
            MediaDiscoveryBatchResult(
                source = AssetSourceKind.PIXABAY,
                assets = emptyList(),
                statusNoteFa = "خطای Pixabay: ${UapsSecretRedactor.redact(err.message ?: "error")}",
                statusNoteEn = UapsSecretRedactor.redact(err.message ?: "Pixabay error"),
            )
        }
    }

    /**
     * Ingests a user-provided local media asset (from Photo Picker) or external link, strictly running
     * [CopyrightAndRightsIntelligence.classifyInitialVerificationStatus] so unverified links are never
     * silently cleared for commercial publishing.
     */
    fun ingestUserAuthorizedAsset(
        tenantId: String,
        title: String,
        mediaKind: AssetMediaKind,
        sourceKind: AssetSourceKind,
        sourceUrlOrId: String,
        localOrStreamRef: String?,
        originalCreator: String?,
        licenseType: AssetLicenseType,
        licenseEvidence: String,
        allowsCommercialUse: Boolean,
        allowsEditing: Boolean,
        allowsDerivativeWork: Boolean,
        allowsRedistribution: Boolean,
        allowsTranslationAndDubbing: Boolean,
        attributionRequired: Boolean,
        attributionText: String?,
        licenseRestrictions: String = "",
        durationMs: Long? = null,
        expiresAtEpochMs: Long? = null,
    ): LicensedMediaAssetRecord {
        val now = clockEpochMs()
        val status = CopyrightAndRightsIntelligence.classifyInitialVerificationStatus(
            licenseType = licenseType,
            allowsCommercialUse = allowsCommercialUse,
            allowsEditing = allowsEditing,
            allowsDerivativeWork = allowsDerivativeWork,
            attributionRequired = attributionRequired,
            attributionText = attributionText,
            expiresAtEpochMs = expiresAtEpochMs,
            nowEpochMs = now,
        )
        return LicensedMediaAssetRecord(
            assetId = "ast-${UUID.randomUUID().toString().take(8)}",
            ownerTenantId = tenantId,
            title = title.trim().ifBlank { "Darayi-${now % 10000}" },
            mediaKind = mediaKind,
            sourceKind = sourceKind,
            originalSourceName = when (sourceKind) {
                AssetSourceKind.AFRINA_AI_GENERATED -> "AFRINA AI Studio"
                AssetSourceKind.USER_AUTHORIZED_LOCAL -> "Founder / Client Local Library"
                AssetSourceKind.USER_AUTHORIZED_LINK -> "Authorized External License"
                AssetSourceKind.WIKIMEDIA_COMMONS -> "Wikimedia Commons"
                AssetSourceKind.INTERNET_ARCHIVE -> "Internet Archive"
                AssetSourceKind.PIXABAY -> "Pixabay"
                AssetSourceKind.YOUTUBE_AUDIO_LIBRARY -> "YouTube Audio Library"
            },
            originalCreator = originalCreator?.trim()?.takeIf { it.isNotBlank() },
            sourceUrlOrId = sourceUrlOrId.trim(),
            localOrStreamRef = localOrStreamRef?.trim()?.takeIf { it.isNotBlank() },
            durationMs = durationMs,
            licenseType = licenseType,
            licenseEvidence = licenseEvidence.trim().ifBlank { "Declared upon ingest: ${licenseType.displayNameEn}" },
            allowsCommercialUse = allowsCommercialUse,
            allowsEditing = allowsEditing,
            allowsDerivativeWork = allowsDerivativeWork,
            allowsRedistribution = allowsRedistribution,
            allowsTranslationAndDubbing = allowsTranslationAndDubbing,
            attributionRequired = attributionRequired,
            attributionText = attributionText?.trim()?.takeIf { it.isNotBlank() },
            licenseRestrictions = licenseRestrictions.trim(),
            expiresAtEpochMs = expiresAtEpochMs,
            verificationStatus = status,
            createdAtEpochMs = now,
        )
    }

    private fun inferKindFromFilename(name: String): AssetMediaKind {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".mp4") || lower.endsWith(".webm") || lower.endsWith(".ogv") -> AssetMediaKind.VIDEO
            lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".ogg") -> AssetMediaKind.AUDIO
            lower.endsWith(".pdf") -> AssetMediaKind.DOCUMENT
            else -> AssetMediaKind.IMAGE
        }
    }

    companion object {
        const val PIXABAY_VAULT_ALIAS = "pixabay_api_key"
        const val DEFAULT_WIKIMEDIA_BASE_URL = "https://commons.wikimedia.org/"
        const val DEFAULT_IA_BASE_URL = "https://archive.org/"
        const val DEFAULT_PIXABAY_BASE_URL = "https://pixabay.com/"
    }
}
