package com.example.afrina.core.integrations

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

@JsonClass(generateAdapter = true)
data class GitHubRepoDto(
    val id: Long,
    val name: String,
    @Json(name = "full_name") val fullName: String,
    val private: Boolean = false,
    @Json(name = "default_branch") val defaultBranch: String = "main",
    val description: String? = null,
    val language: String? = null,
    @Json(name = "html_url") val htmlUrl: String = "",
)

@JsonClass(generateAdapter = true)
data class GitHubBranchCommitDto(
    val sha: String,
    val url: String = "",
)

@JsonClass(generateAdapter = true)
data class GitHubBranchDto(
    val name: String,
    val commit: GitHubBranchCommitDto,
    val protected: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class GitHubCommitDetailAuthorDto(
    val name: String = "",
    val date: String = "",
)

@JsonClass(generateAdapter = true)
data class GitHubCommitInnerDto(
    val message: String = "",
    val author: GitHubCommitDetailAuthorDto? = null,
)

@JsonClass(generateAdapter = true)
data class GitHubCommitItemDto(
    val sha: String,
    val commit: GitHubCommitInnerDto,
)

@JsonClass(generateAdapter = true)
data class GitHubContentDto(
    val name: String,
    val path: String,
    val sha: String,
    val type: String, // "file" or "dir"
    val content: String? = null,
    val encoding: String? = null,
)

@JsonClass(generateAdapter = true)
data class GitHubTagDto(
    val name: String,
    val commit: GitHubBranchCommitDto,
)

@JsonClass(generateAdapter = true)
data class GitHubReleaseDto(
    val id: Long,
    @Json(name = "tag_name") val tagName: String,
    val name: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @Json(name = "html_url") val htmlUrl: String = "",
)

@JsonClass(generateAdapter = true)
data class GitHubCreateRefRequest(
    val ref: String, // "refs/heads/<branch>"
    val sha: String,
)

@JsonClass(generateAdapter = true)
data class GitHubRefResponseDto(
    val ref: String,
)

@JsonClass(generateAdapter = true)
data class GitHubUpsertFileRequest(
    val message: String,
    val content: String, // Base64
    val branch: String,
    val sha: String? = null,
)

@JsonClass(generateAdapter = true)
data class GitHubUpsertFileResponseDto(
    val content: GitHubContentDto? = null,
)

@JsonClass(generateAdapter = true)
data class GitHubCreatePullRequestBody(
    val title: String,
    val head: String,
    val base: String,
    val body: String = "",
)

@JsonClass(generateAdapter = true)
data class GitHubPullRequestDto(
    val id: Long,
    val number: Int,
    val title: String,
    val state: String,
    @Json(name = "html_url") val htmlUrl: String = "",
)

@JsonClass(generateAdapter = true)
data class GitHubWorkflowDto(
    val id: Long,
    val name: String,
    val path: String,
    val state: String,
)

@JsonClass(generateAdapter = true)
data class GitHubWorkflowsResponseDto(
    @Json(name = "total_count") val totalCount: Int = 0,
    val workflows: List<GitHubWorkflowDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class GitHubWorkflowRunDto(
    val id: Long,
    val name: String? = null,
    val status: String? = null,
    val conclusion: String? = null,
    @Json(name = "head_branch") val headBranch: String? = null,
    @Json(name = "head_sha") val headSha: String? = null,
    @Json(name = "html_url") val htmlUrl: String = "",
)

@JsonClass(generateAdapter = true)
data class GitHubWorkflowRunsResponseDto(
    @Json(name = "total_count") val totalCount: Int = 0,
    @Json(name = "workflow_runs") val workflowRuns: List<GitHubWorkflowRunDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class GitHubWorkflowStepDto(
    val name: String,
    val status: String? = null,
    val conclusion: String? = null,
    val number: Int = 0,
)

@JsonClass(generateAdapter = true)
data class GitHubWorkflowJobDto(
    val id: Long,
    val name: String,
    val status: String? = null,
    val conclusion: String? = null,
    val steps: List<GitHubWorkflowStepDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class GitHubWorkflowJobsResponseDto(
    @Json(name = "total_count") val totalCount: Int = 0,
    val jobs: List<GitHubWorkflowJobDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class GitHubArtifactDto(
    val id: Long,
    val name: String,
    @Json(name = "size_in_bytes") val sizeInBytes: Long = 0L,
    val expired: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class GitHubArtifactsResponseDto(
    @Json(name = "total_count") val totalCount: Int = 0,
    val artifacts: List<GitHubArtifactDto> = emptyList(),
)

/**
 * Real GitHub REST API v3 Retrofit contract.
 */
interface GitHubApiService {
    @GET("user/repos")
    suspend fun listUserRepositories(
        @Header("Authorization") bearerAuth: String,
        @Header("Accept") accept: String = "application/vnd.github+json",
        @Query("per_page") perPage: Int = 20,
    ): Response<List<GitHubRepoDto>>

    @GET("repos/{owner}/{repo}")
    suspend fun getRepository(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<GitHubRepoDto>

    @GET("repos/{owner}/{repo}/branches")
    suspend fun listBranches(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<List<GitHubBranchDto>>

    @GET("repos/{owner}/{repo}/commits")
    suspend fun listCommits(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Query("per_page") perPage: Int = 10,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<List<GitHubCommitItemDto>>

    @GET("repos/{owner}/{repo}/tags")
    suspend fun listTags(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<List<GitHubTagDto>>

    @GET("repos/{owner}/{repo}/releases")
    suspend fun listReleases(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<List<GitHubReleaseDto>>

    @GET("repos/{owner}/{repo}/contents/{path}")
    suspend fun getContent(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path("path", encoded = true) path: String,
        @Query("ref") ref: String? = null,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<GitHubContentDto>

    @GET("repos/{owner}/{repo}/contents/{path}")
    suspend fun listDirectoryContents(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path("path", encoded = true) path: String = "",
        @Query("ref") ref: String? = null,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<List<GitHubContentDto>>

    @GET("repos/{owner}/{repo}/pulls/{pullNumber}/files")
    suspend fun listPullRequestFiles(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path("pullNumber") pullNumber: Int,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<List<GitHubPullFileDto>>

    @POST("repos/{owner}/{repo}/git/refs")
    suspend fun createBranchRef(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Body body: GitHubCreateRefRequest,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<GitHubRefResponseDto>

    @PUT("repos/{owner}/{repo}/contents/{path}")
    suspend fun upsertFile(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path("path", encoded = true) path: String,
        @Body body: GitHubUpsertFileRequest,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<GitHubUpsertFileResponseDto>

    @POST("repos/{owner}/{repo}/pulls")
    suspend fun createPullRequest(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Body body: GitHubCreatePullRequestBody,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<GitHubPullRequestDto>

    @GET("repos/{owner}/{repo}/actions/workflows")
    suspend fun listWorkflows(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<GitHubWorkflowsResponseDto>

    @GET("repos/{owner}/{repo}/actions/runs")
    suspend fun listWorkflowRuns(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Query("per_page") perPage: Int = 10,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<GitHubWorkflowRunsResponseDto>

    @POST("repos/{owner}/{repo}/actions/runs/{runId}/rerun")
    suspend fun rerunWorkflow(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path("runId") runId: Long,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<Unit>

    @GET("repos/{owner}/{repo}/actions/runs/{runId}/jobs")
    suspend fun listWorkflowRunJobs(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path("runId") runId: Long,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<GitHubWorkflowJobsResponseDto>

    @GET("repos/{owner}/{repo}/actions/runs/{runId}/artifacts")
    suspend fun listWorkflowRunArtifacts(
        @Header("Authorization") bearerAuth: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path("runId") runId: Long,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<GitHubArtifactsResponseDto>
}

@JsonClass(generateAdapter = true)
data class GitHubPullFileDto(
    val filename: String,
    val status: String = "",
    val additions: Int = 0,
    val deletions: Int = 0,
    val patch: String? = null,
)
