package com.example.mochi_pet.core.update

import com.example.mochi_pet.BuildConfig
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

data class AppUpdate(
    val version: String,
    val releaseUrl: String,
    val notes: String,
    val apkUrl: String?,
)

sealed interface AppUpdateCheck {
    data class Available(val update: AppUpdate) : AppUpdateCheck
    data object Current : AppUpdateCheck
    data object Unavailable : AppUpdateCheck
    data object MirrorPending : AppUpdateCheck
}

enum class ExtensionApk { MIJIA, TERMUX, WEBDAV, HOMEASSISTANT, WORKBUDDY, HEADSET, AGENTLINK }

data class ApkDownload(val url: String, val prerelease: Boolean)

class AppUpdateClient(
    client: OkHttpClient = OkHttpClient(),
) {
    private val client = client.newBuilder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    private fun latestRelease(useCnb: Boolean): GitHubRelease {
        val release = json.decodeFromString<GitHubRelease>(fetch(if (useCnb) CNB_RELEASE_INDEX else LATEST_RELEASE_API))
        if (release.draft || release.prerelease || !release.tagName.matches(Regex("""v\d+\.\d+\.\d+"""))) {
            throw IOException("Invalid stable release.")
        }
        return release
    }

    suspend fun check(supportedAbis: List<String>, systemLocale: Locale): AppUpdate? =
        (checkResult(supportedAbis, systemLocale) as? AppUpdateCheck.Available)?.update

    suspend fun checkResult(supportedAbis: List<String>, systemLocale: Locale): AppUpdateCheck = withContext(Dispatchers.IO) {
        val useCnb = systemLocale.language == Locale.CHINESE.language
        val release = try {
            latestRelease(useCnb)
        } catch (_: IOException) {
            return@withContext AppUpdateCheck.Unavailable
        } catch (_: SerializationException) {
            return@withContext AppUpdateCheck.Unavailable
        }
        val latest = SemanticVersion.parse(release.tagName)
            ?: return@withContext AppUpdateCheck.Unavailable
        val current = SemanticVersion.parse(BuildConfig.VERSION_NAME)
            ?: return@withContext AppUpdateCheck.Unavailable
        if (latest <= current) {
            return@withContext AppUpdateCheck.Current
        }
        val apk = (supportedAbis + "universal").firstNotNullOfOrNull { abi ->
            release.publishedAsset(UPDATE_RELEASE_REPOSITORY, "Mochi-v$latest-$abi.apk")
        }
        if (useCnb) {
            val mirrorAsset = apk ?: release.publishedAsset(
                UPDATE_RELEASE_REPOSITORY,
                "Mochi-v$latest-SHA256SUMS.txt",
            ) ?: return@withContext AppUpdateCheck.MirrorPending
            mirrorFailure(release.downloadUrl(mirrorAsset, useCnb), mirrorAsset.size)?.let { return@withContext it }
        }
        AppUpdateCheck.Available(AppUpdate(
            version = latest.toString(),
            releaseUrl = if (useCnb) "$CNB_RELEASE_PAGE_ROOT/${release.tagName}"
                else "https://github.com/$UPDATE_RELEASE_REPOSITORY/releases/tag/${release.tagName}",
            notes = release.body.trim().take(MAX_NOTES_CHARS),
            apkUrl = apk?.let { release.downloadUrl(it, useCnb) },
        ))
    }

    suspend fun extensionDownload(extension: ExtensionApk, systemLocale: Locale): ApkDownload = withContext(Dispatchers.IO) {
        val useCnb = extension != ExtensionApk.AGENTLINK && systemLocale.language == Locale.CHINESE.language
        val repository = if (extension == ExtensionApk.AGENTLINK) AGENTLINK_RELEASE_REPOSITORY else UPDATE_RELEASE_REPOSITORY
        val release = try {
            if (extension == ExtensionApk.AGENTLINK) {
                json.decodeFromString<List<GitHubRelease>>(
                    fetch("https://api.github.com/repos/$repository/releases?per_page=10"),
                ).firstOrNull { !it.draft } ?: throw IOException("No published AgentLink release is available.")
            } else {
                latestRelease(useCnb)
            }
        } catch (error: SerializationException) {
            throw IOException("Release metadata is invalid.", error)
        }
        val version = SemanticVersion.parse(release.tagName) ?: throw IOException("Release version is invalid.")
        val name = when (extension) {
            ExtensionApk.MIJIA -> "Mochi-Mijia-Extension-v$version.apk"
            ExtensionApk.TERMUX -> "Mochi-Termux-Extension-v$version.apk"
            ExtensionApk.WEBDAV -> "Mochi-WebDAV-Extension-v$version.apk"
            ExtensionApk.HOMEASSISTANT -> "Mochi-HomeAssistant-Extension-v$version.apk"
            ExtensionApk.WORKBUDDY -> "Mochi-WorkBuddy-Extension-v$version.apk"
            ExtensionApk.HEADSET -> "Mochi-Headset-Extension-v$version.apk"
            ExtensionApk.AGENTLINK -> "agentlink-$version.apk"
        }
        val asset = release.publishedAsset(repository, name)
            ?: throw IOException("The extension APK is not available in this release.")
        val url = release.downloadUrl(asset, useCnb)
        if (useCnb && mirrorFailure(url, asset.size) != null) throw IOException("Extension mirror unavailable.")
        ApkDownload(url, release.prerelease)
    }

    private fun mirrorFailure(url: String, expectedSize: Long): AppUpdateCheck? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mochi-Android/${BuildConfig.VERSION_NAME}")
            .head()
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    200 -> if (response.header("Content-Length")?.toLongOrNull() == expectedSize) null
                        else AppUpdateCheck.MirrorPending
                    404 -> AppUpdateCheck.MirrorPending
                    else -> AppUpdateCheck.Unavailable
                }
            }
        } catch (_: IOException) {
            AppUpdateCheck.Unavailable
        }
    }

    private fun fetch(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", if (url == CNB_RELEASE_INDEX) "*/*" else "application/vnd.github+json")
            .header("User-Agent", "Mochi-Android/${BuildConfig.VERSION_NAME}")
            .get()
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Release request failed (HTTP ${response.code}).")
            val body = response.body
            if (body.contentLength() > MAX_RESPONSE_BYTES) throw IOException("Release metadata is too large.")
            val source = body.source()
            source.request(MAX_RESPONSE_BYTES + 1)
            if (source.buffer.size > MAX_RESPONSE_BYTES) throw IOException("Release metadata is too large.")
            source.readUtf8()
        }
    }
}

internal data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion): Int =
        compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val PATTERN = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)$")

        fun parse(value: String): SemanticVersion? {
            val match = PATTERN.matchEntire(value.trim()) ?: return null
            return SemanticVersion(
                major = match.groupValues[1].toIntOrNull() ?: return null,
                minor = match.groupValues[2].toIntOrNull() ?: return null,
                patch = match.groupValues[3].toIntOrNull() ?: return null,
            )
        }
    }
}

@Serializable
private data class GitHubRelease(
    @SerialName("tag_name")
    val tagName: String,
    @SerialName("html_url")
    val htmlUrl: String,
    val body: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubReleaseAsset> = emptyList(),
) {
    fun downloadUrl(asset: GitHubReleaseAsset, useCnb: Boolean) =
        if (useCnb) "$CNB_RELEASE_ROOT/$tagName/${asset.name}" else asset.browserDownloadUrl

    fun publishedAsset(repository: String, name: String): GitHubReleaseAsset? {
        val expectedUrl = "https://github.com/$repository/releases/download/$tagName/$name"
        return assets.firstOrNull {
            it.name == name && it.state == "uploaded" && it.size > 0 && it.browserDownloadUrl == expectedUrl
        }
    }
}

@Serializable
private data class GitHubReleaseAsset(
    val name: String,
    @SerialName("browser_download_url")
    val browserDownloadUrl: String,
    val state: String,
    val size: Long,
)

internal const val UPDATE_RELEASE_REPOSITORY = "gongpx20069/hi-mochi"
internal const val AGENTLINK_RELEASE_REPOSITORY = "gongpx20069/android-agent-link"
internal const val CNB_RELEASE_INDEX = "https://cnb.cool/hi-mochi/hi-mochi/-/git/raw/updates/latest.json"
internal const val CNB_RELEASE_ROOT = "https://cnb.cool/hi-mochi/hi-mochi/-/releases/download"
internal const val CNB_RELEASE_PAGE_ROOT = "https://cnb.cool/hi-mochi/hi-mochi/-/releases/tag"
internal const val LATEST_RELEASE_API =
    "https://api.github.com/repos/" +
        "$UPDATE_RELEASE_REPOSITORY/releases/latest"
private const val TIMEOUT_SECONDS = 10L
private const val MAX_RESPONSE_BYTES = 256L * 1024L
private const val MAX_NOTES_CHARS = 2_000
