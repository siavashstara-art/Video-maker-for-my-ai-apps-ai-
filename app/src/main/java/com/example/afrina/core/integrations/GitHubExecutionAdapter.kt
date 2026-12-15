package com.example.afrina.core.integrations

import android.util.Base64
import com.example.afrina.core.domain.VaultTransportSecretProvider
import com.example.afrina.core.gateway.CapabilityVerificationStatus
import com.example.afrina.core.gateway.ExecutionPermissionLevel
import com.example.afrina.core.gateway.FounderExecutionGateway
import com.example.afrina.core.gateway.GatewayActionRequest
import com.example.afrina.core.gateway.GatewayExecutionDecision
import com.example.afrina.core.gateway.GatewayScopes
import com.example.afrina.core.model.AgentRole
import com.example.afrina.core.model.TaskPriority
import com.example.afrina.core.network.SecureHttpClientFactory
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory

data class GitHubBuildDiagnosisIssue(
    val titleFa: String,
    val evidence: String,
    val suggestedFixFa: String,
)

data class GitHubRepositoryAnalysisReport(
    val repoFullName: String,
    val status: CapabilityVerificationStatus,
    val defaultBranch: String,
    val branchesCount: Int,
    val latestCommitSha: String?,
    val latestWorkflowStatus: String?,
    val artifactsCount: Int,
    val issuesFound: List<GitHubBuildDiagnosisIssue>,
    val summaryFa: String,
)

/**
 * Gateway-enforced GitHub REST Adapter.
 *
 * Security & Truthfulness:
 * - Reads token strictly from [VaultTransportSecretProvider] (`github_oauth_or_pat_token`) or injected provider;
 *   never hardcodes tokens or exposes them in logs/Room.
 * - Fails closed (`BLOCKED_BY_PERMISSION`) when Founder session or GitHub token is missing.
 * - Enforces Gateway Level 1 (Read/Analyze), Level 2 (Isolated Branch/File/PR), and Level 3 (Merge/Release).
 */
class GitHubExecutionAdapter(
    private val gateway: FounderExecutionGateway,
    private val vaultSecretProvider: VaultTransportSecretProvider,
    baseUrl: String = DEFAULT_GITHUB_BASE_URL,
    okHttpClient: OkHttpClient = SecureHttpClientFactory.createClient(enableBodyLogs = false),
) {
    private val api: GitHubApiService by lazy {
        val moshi = Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(GitHubApiService::class.java)
    }

    fun hasConfiguredToken(): Boolean =
        !vaultSecretProvider.readCredentialForAuthorizedTransport(FounderExecutionGateway.GITHUB_TOKEN_ALIAS)
            .isNullOrBlank()

    suspend fun listAuthorizedRepositories(): Result<List<GitHubRepoDto>> {
        val decision = gateway.evaluateAction(
            GatewayActionRequest(
                actionName = "github.list_repositories",
                targetResource = "user/repos",
                level = ExecutionPermissionLevel.LEVEL_1_READ_ANALYZE,
                requiredScope = GatewayScopes.GITHUB_READ,
                agentRole = AgentRole.ARCHITECT,
                summaryEn = "List authorized GitHub repositories",
                summaryFa = "فهرست مخازن مجاز گیت‌هاب",
            )
        )
        if (decision !is GatewayExecutionDecision.Allowed) {
            val msg = (decision as? GatewayExecutionDecision.Denied)?.reasonFa ?: "نیازمند نشست تأییدشده بنیان‌گذار"
            return Result.failure(SecurityException(msg))
        }
        val token = vaultSecretProvider.readCredentialForAuthorizedTransport(FounderExecutionGateway.GITHUB_TOKEN_ALIAS)
            ?.takeIf { it.isNotBlank() }
            ?: return Result.failure(
                IllegalStateException("BLOCKED_BY_PERMISSION: توکن گیت‌هاب در گاوصندوق ذخیره نشده است.")
            )
        return runCatching {
            val resp = api.listUserRepositories("Bearer $token")
            if (!resp.isSuccessful) {
                throw IllegalStateException("GitHub API ${resp.code()}: خطا در دریافت فهرست مخازن.")
            }
            resp.body().orEmpty()
        }
    }

    suspend fun rerunFailedWorkflow(
        owner: String,
        repo: String,
        runId: Long,
    ): Result<Unit> {
        val decision = gateway.evaluateAction(
            GatewayActionRequest(
                actionName = "github.rerun_workflow",
                targetResource = "$owner/$repo/runs/$runId",
                level = ExecutionPermissionLevel.LEVEL_2_CONTROLLED_ENGINEERING,
                requiredScope = GatewayScopes.GITHUB_BRANCH_PR,
                agentRole = AgentRole.DEPLOYMENT_ASSISTANT,
                summaryEn = "Rerun GitHub Actions workflow #$runId on $owner/$repo",
                summaryFa = "اجرای مجدد Workflow شماره #$runId در $owner/$repo",
            )
        )
        if (decision !is GatewayExecutionDecision.Allowed) {
            return Result.failure(SecurityException((decision as? GatewayExecutionDecision.Denied)?.reasonFa ?: "اجازه اجرای مجدد داده نشد."))
        }
        val token = vaultSecretProvider.readCredentialForAuthorizedTransport(FounderExecutionGateway.GITHUB_TOKEN_ALIAS)
            ?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalStateException("BLOCKED_BY_PERMISSION: توکن گیت‌هاب موجود نیست."))
        return runCatching {
            val resp = api.rerunWorkflow("Bearer $token", owner, repo, runId)
            if (!resp.isSuccessful) {
                throw IllegalStateException("GitHub rerun failed (${resp.code()}).")
            }
        }
    }

    suspend fun inspectRepositoryAndDiagnoseBuild(
        owner: String,
        repo: String,
    ): Result<GitHubRepositoryAnalysisReport> {
        val decision = gateway.evaluateAction(
            GatewayActionRequest(
                actionName = "github.analyze_repository",
                targetResource = "$owner/$repo",
                level = ExecutionPermissionLevel.LEVEL_1_READ_ANALYZE,
                requiredScope = GatewayScopes.GITHUB_READ,
                agentRole = AgentRole.DEBUGGER,
                summaryEn = "Read GitHub repository, branches, tags, releases, workflow runs, and artifacts for $owner/$repo",
                summaryFa = "خواندن مخزن گیت‌هاب، شاخه‌ها، تگ‌ها، انتشارها، اجرای Actions و آرتیفکت‌ها برای $owner/$repo",
            )
        )
        if (decision !is GatewayExecutionDecision.Allowed) {
            val msg = when (decision) {
                is GatewayExecutionDecision.Denied -> decision.reasonFa
                is GatewayExecutionDecision.AwaitingFounderApproval -> decision.reasonFa
                is GatewayExecutionDecision.Allowed -> ""
            }
            return Result.failure(SecurityException(msg))
        }

        val token = vaultSecretProvider.readCredentialForAuthorizedTransport(FounderExecutionGateway.GITHUB_TOKEN_ALIAS)
            ?.takeIf { it.isNotBlank() }
            ?: return Result.failure(
                IllegalStateException(
                    "BLOCKED_BY_PERMISSION: توکن گیت‌هاب در گاوصندوق رمزنگاری‌شده ذخیره نشده است. لطفاً از بخش تنظیمات توکن دسترسی گیت‌هاب (Read/PR) را وارد کنید."
                )
            )
        val authHeader = "Bearer $token"

        return runCatching {
            val repoResp = api.getRepository(authHeader, owner, repo)
            if (!repoResp.isSuccessful) {
                throw IllegalStateException("GitHub API ${repoResp.code()}: ناتوانی در خواندن مخزن $owner/$repo")
            }
            val repoInfo = repoResp.body() ?: throw IllegalStateException("Empty GitHub repository response.")
            val branches = api.listBranches(authHeader, owner, repo).body().orEmpty()
            val commits = api.listCommits(authHeader, owner, repo).body().orEmpty()
            val tags = runCatching { api.listTags(authHeader, owner, repo).body().orEmpty() }.getOrDefault(emptyList())
            val releases = runCatching { api.listReleases(authHeader, owner, repo).body().orEmpty() }.getOrDefault(emptyList())
            val rootItems = runCatching { api.listDirectoryContents(authHeader, owner, repo, "").body().orEmpty() }.getOrDefault(emptyList())
            val runsResp = api.listWorkflowRuns(authHeader, owner, repo).body()
            val runs = runsResp?.workflowRuns.orEmpty()
            val latestRun = runs.firstOrNull()

            val issues = mutableListOf<GitHubBuildDiagnosisIssue>()
            var artifactsCount = 0

            if (latestRun != null) {
                artifactsCount = api.listWorkflowRunArtifacts(authHeader, owner, repo, latestRun.id)
                    .body()?.artifacts?.size ?: 0

                if (latestRun.conclusion == "failure" || latestRun.conclusion == "timed_out" || latestRun.conclusion == "cancelled") {
                    val jobs = api.listWorkflowRunJobs(authHeader, owner, repo, latestRun.id)
                        .body()?.jobs.orEmpty()
                    for (job in jobs) {
                        val failedSteps = job.steps.filter { it.conclusion == "failure" }
                        if (job.conclusion == "failure" || failedSteps.isNotEmpty()) {
                            failedSteps.forEach { step ->
                                issues += GitHubBuildDiagnosisIssue(
                                    titleFa = "شکست مرحله «${step.name}» در Job «${job.name}»",
                                    evidence = "Workflow Run #${latestRun.id} (${latestRun.headBranch ?: repoInfo.defaultBranch}) -> Step #${step.number}: ${step.name} [conclusion=${step.conclusion}]",
                                    suggestedFixFa = suggestFixForStep(step.name),
                                )
                            }
                            if (failedSteps.isEmpty()) {
                                issues += GitHubBuildDiagnosisIssue(
                                    titleFa = "خطا در Job «${job.name}»",
                                    evidence = "Workflow Run #${latestRun.id} -> Job ${job.name} failed",
                                    suggestedFixFa = "بررسی لاگ Job در شاخه ایزوله و اجرای تست قبل از بیلد.",
                                )
                            }
                        }
                    }
                }
                if (artifactsCount == 0 && latestRun.conclusion != "success") {
                    issues += GitHubBuildDiagnosisIssue(
                        titleFa = "خروجی APK یا AAB تولید نشد",
                        evidence = "Run #${latestRun.id} has 0 uploaded artifacts (conclusion=${latestRun.conclusion}).",
                        suggestedFixFa = "رفع خطای مرحله تست/بیلد پیش از آپلود آرتیفکت در workflow.",
                    )
                }
            } else {
                issues += GitHubBuildDiagnosisIssue(
                    titleFa = "هیچ اجرای GitHub Actions ثبت نشده است",
                    evidence = "workflow_runs total_count=0 for $owner/$repo",
                    suggestedFixFa = "بررسی وجود فایل .github/workflows/android-release.yml و فعال بودن Actions.",
                )
            }

            if (branches.none { it.name == repoInfo.defaultBranch && it.protected }) {
                issues += GitHubBuildDiagnosisIssue(
                    titleFa = "شاخه اصلی (${repoInfo.defaultBranch}) محافظت‌شده نیست",
                    evidence = "Branch '${repoInfo.defaultBranch}' protected=false",
                    suggestedFixFa = "فعال‌سازی Branch Protection و الزام PR پیش از merge.",
                )
            }

            val summaryFa = buildString {
                append("تحلیل مخزن ${repoInfo.fullName} انجام شد: ")
                append("${branches.size} شاخه، ${tags.size} تگ، ${releases.size} انتشار، ${rootItems.size} آیتم ریشه، ")
                append("آخرین وضعیت CI: ${latestRun?.conclusion ?: latestRun?.status ?: "نامشخص"}، ")
                append("آرتیفکت‌ها: $artifactsCount، ")
                append("موارد یافت‌شده: ${issues.size}.")
            }

            GitHubRepositoryAnalysisReport(
                repoFullName = repoInfo.fullName,
                status = CapabilityVerificationStatus.IMPLEMENTED_AND_VERIFIED,
                defaultBranch = repoInfo.defaultBranch,
                branchesCount = branches.size,
                latestCommitSha = commits.firstOrNull()?.sha,
                latestWorkflowStatus = latestRun?.conclusion ?: latestRun?.status,
                artifactsCount = artifactsCount,
                issuesFound = issues,
                summaryFa = summaryFa,
            )
        }
    }

    suspend fun createIsolatedBranchAndPullRequest(
        owner: String,
        repo: String,
        baseBranch: String,
        newBranch: String,
        baseSha: String,
        filePath: String,
        fileContentText: String,
        commitMessage: String,
        prTitle: String,
        prBody: String,
    ): Result<GitHubPullRequestDto> {
        val decision = gateway.evaluateAction(
            GatewayActionRequest(
                actionName = "github.create_isolated_pr",
                targetResource = "$owner/$repo:$newBranch",
                level = ExecutionPermissionLevel.LEVEL_2_CONTROLLED_ENGINEERING,
                requiredScope = GatewayScopes.GITHUB_BRANCH_PR,
                agentRole = AgentRole.PROGRAMMER,
                summaryEn = "Create isolated branch $newBranch and open PR against $baseBranch",
                summaryFa = "ساخت شاخه ایزوله $newBranch و ثبت Pull Request به $baseBranch",
            )
        )
        if (decision !is GatewayExecutionDecision.Allowed) {
            return Result.failure(SecurityException((decision as? GatewayExecutionDecision.Denied)?.reasonFa ?: "اجازه ثبت PR داده نشد."))
        }

        val token = vaultSecretProvider.readCredentialForAuthorizedTransport(FounderExecutionGateway.GITHUB_TOKEN_ALIAS)
            ?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalStateException("توکن گیت‌هاب در گاوصندوق وجود ندارد."))
        val auth = "Bearer $token"

        return runCatching {
            val refRes = api.createBranchRef(
                bearerAuth = auth,
                owner = owner,
                repo = repo,
                body = GitHubCreateRefRequest(ref = "refs/heads/$newBranch", sha = baseSha),
            )
            if (!refRes.isSuccessful) {
                throw IllegalStateException("GitHub branch creation failed (${refRes.code()}).")
            }
            val encoded = Base64.encodeToString(fileContentText.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val fileRes = api.upsertFile(
                bearerAuth = auth,
                owner = owner,
                repo = repo,
                path = filePath,
                body = GitHubUpsertFileRequest(
                    message = commitMessage,
                    content = encoded,
                    branch = newBranch,
                ),
            )
            if (!fileRes.isSuccessful) {
                throw IllegalStateException("GitHub file commit failed (${fileRes.code()}).")
            }
            val prRes = api.createPullRequest(
                bearerAuth = auth,
                owner = owner,
                repo = repo,
                body = GitHubCreatePullRequestBody(
                    title = prTitle,
                    head = newBranch,
                    base = baseBranch,
                    body = prBody,
                ),
            )
            if (!prRes.isSuccessful) {
                throw IllegalStateException("GitHub PR creation failed (${prRes.code()}).")
            }
            prRes.body() ?: throw IllegalStateException("Empty PR response from GitHub.")
        }
    }

    /**
     * Sensitive Level-3 action: merging to main or publishing a GitHub release ALWAYS requires explicit Founder approval.
     */
    suspend fun requestMergeOrReleaseAction(
        owner: String,
        repo: String,
        targetBranchOrTag: String,
        approvalId: String? = null,
    ): GatewayExecutionDecision =
        gateway.evaluateAction(
            GatewayActionRequest(
                actionName = "github.merge_or_release",
                targetResource = "$owner/$repo@$targetBranchOrTag",
                level = ExecutionPermissionLevel.LEVEL_3_FOUNDER_APPROVAL,
                requiredScope = GatewayScopes.GITHUB_MERGE_RELEASE,
                approvalId = approvalId,
                agentRole = AgentRole.DEPLOYMENT_ASSISTANT,
                riskLevel = TaskPriority.CRITICAL,
                summaryEn = "Merge or publish release on $owner/$repo ($targetBranchOrTag)",
                summaryFa = "ادغام در شاخه اصلی یا انتشار نسخه برای $owner/$repo ($targetBranchOrTag)",
            )
        )

    private fun suggestFixForStep(stepName: String): String {
        val lower = stepName.lowercase()
        return when {
            "ksp" in lower || "compile" in lower ->
                "خطای کامپایل یا KSP؛ اجرای ایزوله و بررسی نسخه Kotlin/KSP یا خطاهای تایپ در فایل تغییر یافته."
            "sign" in lower || "keystore" in lower || "packagedebug" in lower ->
                "نبود فایل keystore در CI؛ اطمینان از وجود debug.keystore یا Secret امضای Release."
            "test" in lower ->
                "شکست تست واحد/Robolectric؛ اجرای ./gradlew :app:testDebugUnitTest روی شاخه ایزوله و اصلاح منطق."
            else ->
                "بازبینی خروجی دقیق این مرحله و اجرای اصلاح روی شاخه ایزوله."
        }
    }

    companion object {
        const val DEFAULT_GITHUB_BASE_URL = "https://api.github.com/"
    }
}
