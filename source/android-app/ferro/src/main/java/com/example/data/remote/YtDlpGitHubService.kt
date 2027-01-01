package com.example.data.remote

import com.example.core.AppText
import com.example.data.local.YtDlpReleaseEntity
import com.example.data.model.YtDlpChannel
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Headers
import retrofit2.http.Path
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
data class GitHubReleaseDto(
    @Json(name = "tag_name") val tagName: String = "",
    @Json(name = "name") val name: String? = null,
    @Json(name = "published_at") val publishedAt: String? = null,
    @Json(name = "body") val body: String? = null,
    @Json(name = "html_url") val htmlUrl: String? = null,
    @Json(name = "assets") val assets: List<GitHubAssetDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class GitHubAssetDto(
    @Json(name = "name") val name: String = "",
    @Json(name = "size") val size: Long = 0L,
    @Json(name = "browser_download_url") val downloadUrl: String = ""
)

interface GitHubReleasesApi {
    @Headers(
        "Accept: application/vnd.github+json",
        "User-Agent: YoutubeRust-Android/0.1"
    )
    @GET("repos/{owner}/{repo}/releases/latest")
    suspend fun getLatestRelease(
        @Path("owner") owner: String,
        @Path("repo") repo: String
    ): GitHubReleaseDto
}

object YtDlpReleaseParser {
    private val LINKED_BADGE_REGEX = Regex("\\[!\\[[^\\]]*]\\([^)]*\\)]\\([^)]*\\)")
    private val IMAGE_BADGE_REGEX = Regex("!\\[[^\\]]*]\\([^)]*\\)")
    private val HTML_IMG_REGEX = Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val MD_LINK_REGEX = Regex("\\[([^\\]]+)]\\([^)]*\\)")

    fun stripMarkdownBadges(raw: String): String {
        val cleaned = raw
            .replace(LINKED_BADGE_REGEX, "")
            .replace(IMAGE_BADGE_REGEX, "")
            .replace(HTML_IMG_REGEX, "")
            .replace(MD_LINK_REGEX, "$1")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.all { ch -> ch == '-' || ch == '=' || ch == '|' || ch == ' ' } }
            .take(6)
            .joinToString("\n")
            .take(420)
        return cleaned.ifBlank { AppText.t("Không có ghi chú phát hành.", "No release notes.") }
    }

    fun toEntity(channel: YtDlpChannel, dto: GitHubReleaseDto, nowMillis: Long = System.currentTimeMillis()): YtDlpReleaseEntity {
        val cleanNotes = stripMarkdownBadges(dto.body ?: AppText.t("Không có ghi chú phát hành.", "No release notes."))

        return YtDlpReleaseEntity(
            channel = channel.name,
            tagName = dto.tagName.ifBlank { "unknown" },
            releaseName = dto.name?.ifBlank { dto.tagName } ?: dto.tagName,
            publishedAt = dto.publishedAt?.substringBefore("T") ?: "N/A",
            notesPreview = cleanNotes,
            htmlUrl = dto.htmlUrl ?: "https://github.com/${channel.githubOwner}/${channel.githubRepo}/releases",
            assetCount = dto.assets.size,
            checkedAtMillis = nowMillis
        )
    }

    fun isUpdateAvailable(currentTag: String, latestTag: String): Boolean {
        val current = currentTag.trim()
        val latest = latestTag.trim()
        if (latest.isBlank() || latest == "unknown") return false
        if (current.isBlank()) return true
        return latest != current && latest > current
    }
}

class YtDlpGitHubService(
    private val api: GitHubReleasesApi = createDefaultApi()
) {
    suspend fun fetchLatestRelease(channel: YtDlpChannel): Result<YtDlpReleaseEntity> = runCatching {
        val dto = api.getLatestRelease(channel.githubOwner, channel.githubRepo)
        YtDlpReleaseParser.toEntity(channel, dto)
    }

    companion object {
        fun createDefaultApi(): GitHubReleasesApi {
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
            val moshi = Moshi.Builder()
                .add(KotlinJsonAdapterFactory())
                .build()
            return Retrofit.Builder()
                .baseUrl("https://api.github.com/")
                .client(client)
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
                .create(GitHubReleasesApi::class.java)
        }
    }
}
