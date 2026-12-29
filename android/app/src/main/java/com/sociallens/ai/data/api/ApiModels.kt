package com.sociallens.ai.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class Platform(val wireName: String, val label: String) {
    @SerialName("threads") THREADS("threads", "Threads"),
    @SerialName("x") X("x", "X"),
    @SerialName("tiktok") TIKTOK("tiktok", "TikTok"),
    @SerialName("bluesky") BLUESKY("bluesky", "Bluesky"),
    @SerialName("mastodon") MASTODON("mastodon", "Mastodon"),
}

@Serializable
enum class MatchType(val wireName: String) {
    @SerialName("exact") EXACT("exact"),
    @SerialName("similar") SIMILAR("similar"),

    /** Found on a platform by keyword, but the picture itself is different. */
    @SerialName("topic") TOPIC("topic"),
}

enum class SortOrder(val wireName: String) {
    MOST_SIMILAR("similarity_desc"),
    LEAST_SIMILAR("similarity_asc"),
    NEWEST("newest"),
}

@Serializable
data class ImageItem(
    val id: String,
    val platform: Platform,
    @SerialName("source_url") val sourceUrl: String,
    /** User name of whoever posted it, if the link or the platform tells. */
    val author: String? = null,
    val caption: String? = null,
    @SerialName("posted_at") val postedAt: String? = null,
    @SerialName("indexed_at") val indexedAt: String,
    @SerialName("thumbnail_path") val thumbnailPath: String,
)

@Serializable
data class ImagePage(val items: List<ImageItem>, val total: Int)

@Serializable
data class IndexResponse(val created: Int, val items: List<ImageItem>)

@Serializable
data class SearchResult(
    val image: ImageItem,
    @SerialName("match_type") val matchType: MatchType,
    /** Null when there was no query image to compare with. */
    val score: Double?,
)

/** Outcome of the live keyword search on one platform. */
@Serializable
data class LiveStatus(
    val platform: Platform,
    /** False when the server has no way to search this platform. */
    val available: Boolean,
    val found: Int,
    val error: String?,
    /** The single words that were tried because the whole phrase found nothing here. */
    @SerialName("broadened_to") val broadenedTo: String? = null,
)

/** What a vision AI saw in the query image. */
@Serializable
data class AiInsight(
    val provider: String? = null,
    val description: String? = null,
    val keywords: String? = null,
    @SerialName("keywords_en") val keywordsEn: String? = null,
    val error: String? = null,
)

@Serializable
data class PlatformStatus(
    val platform: Platform,
    @SerialName("automatic_search_available") val automaticSearchAvailable: Boolean,
    @SerialName("automatic_search_message") val automaticSearchMessage: String,
    @SerialName("post_import_available") val postImportAvailable: Boolean,
    @SerialName("post_import_message") val postImportMessage: String,
)

@Serializable
data class SearchResponse(
    @SerialName("search_id") val searchId: String,
    @SerialName("created_at") val createdAt: String,
    val counts: Map<String, Int>,
    val items: List<SearchResult>,
    val total: Int,
    val platforms: List<PlatformStatus>,
    val live: List<LiveStatus>,
    val ai: AiInsight? = null,
)

@Serializable
data class Stats(
    @SerialName("indexed_images") val indexedImages: Int,
    @SerialName("saved_searches") val savedSearches: Int,
    @SerialName("matches_found") val matchesFound: Int,
)

@Serializable
data class Health(
    val version: String,
    /** Platforms that are searched live by keyword. */
    @SerialName("live_platforms") val livePlatforms: List<Platform>,
    @SerialName("ai_providers") val aiProviders: List<String>,
)

@Serializable
internal data class ErrorBody(val error: Detail) {
    @Serializable
    data class Detail(val code: String, val message: String)
}
