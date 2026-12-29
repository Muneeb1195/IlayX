package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.net.GitHubReleaseChecker
import com.bennybar.luli_for_reddit.feature.about.InAppUpdateManager
import com.bennybar.luli_for_reddit.feature.feed.computePrefetchUrls
import com.bennybar.luli_for_reddit.feature.feed.tweetContentType
import com.bennybar.luli_for_reddit.model.LinkPreview
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Poll
import com.bennybar.luli_for_reddit.model.PollChoice
import com.bennybar.luli_for_reddit.model.QuotedTweet
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.XArticle
import com.bennybar.luli_for_reddit.model.XUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterAndUiPolishTest {

    private fun sampleUser(id: String, avatar: String = "") = XUser(
        id = id,
        handle = "user_$id",
        displayName = "User $id",
        avatarUrl = avatar,
    )

    @Test
    fun parseLatestReleaseJson_extractsMetadataNotesAndBestAbiAsset() {
        val repoUrl = GitHubReleaseChecker.REPO_URL
        val json = """
            {
              "tag_name": "v3.2.0",
              "name": "Ilay for X v3.2.0",
              "body": "- 120fps feed scrolling\n- Safe in-app APK updater",
              "published_at": "2026-12-28T18:30:00Z",
              "html_url": "$repoUrl/releases/tag/v3.2.0",
              "assets": [
                {
                  "name": "ilay-for-x-debug.apk",
                  "size": 10485760,
                  "browser_download_url": "$repoUrl/releases/download/v3.2.0/ilay-for-x-debug.apk"
                },
                {
                  "name": "ilay-for-x-v3.2.0-armeabi-v7a-release.apk",
                  "size": 16777216,
                  "browser_download_url": "$repoUrl/releases/download/v3.2.0/ilay-for-x-v3.2.0-armeabi-v7a-release.apk"
                },
                {
                  "name": "ilay-for-x-v3.2.0-arm64-v8a-release.apk",
                  "size": 19398656,
                  "browser_download_url": "$repoUrl/releases/download/v3.2.0/ilay-for-x-v3.2.0-arm64-v8a-release.apk"
                }
              ]
            }
        """.trimIndent()

        val info = GitHubReleaseChecker.parseLatestReleaseJson(json, listOf("arm64-v8a", "armeabi-v7a"))
        assertNotNull(info)
        assertEquals("v3.2.0", info!!.tagName)
        assertEquals("Ilay for X v3.2.0", info.releaseName)
        assertTrue(info.releaseNotes.contains("120fps feed scrolling"))
        assertEquals("2026-12-28T18:30:00Z", info.publishedAt)
        assertEquals("arm64-v8a", info.matchedAbi)
        assertEquals("ilay-for-x-v3.2.0-arm64-v8a-release.apk", info.apkFileName)
        assertEquals(19398656L, info.apkSizeBytes)
        assertEquals("$repoUrl/releases/download/v3.2.0/ilay-for-x-v3.2.0-arm64-v8a-release.apk", info.apkDownloadUrl)
    }

    @Test
    fun formatBytes_rendersHumanReadableSizes() {
        assertEquals("0 B", GitHubReleaseChecker.formatBytes(0L))
        assertEquals("512 B", GitHubReleaseChecker.formatBytes(512L))
        assertEquals("256 KB", GitHubReleaseChecker.formatBytes(256 * 1024L))
        assertEquals("18.5 MB", GitHubReleaseChecker.formatBytes(19_398_656L))
    }

    @Test
    fun updaterHelpers_throttleSkipProgressAndZipMagicCheck() {
        val twelveHours = 12L * 60L * 60L * 1000L
        assertTrue(InAppUpdateManager.shouldRunAutoCheck(lastCheckMs = 0L, nowMs = 1_000L, throttleMs = twelveHours))
        assertFalse(InAppUpdateManager.shouldRunAutoCheck(lastCheckMs = 10_000L, nowMs = 10_000L + 60_000L, throttleMs = twelveHours))
        assertTrue(InAppUpdateManager.shouldRunAutoCheck(lastCheckMs = 10_000L, nowMs = 10_000L + twelveHours, throttleMs = twelveHours))

        assertTrue(InAppUpdateManager.isVersionSkipped("v3.2.0", "V3.2.0"))
        assertFalse(InAppUpdateManager.isVersionSkipped("v3.3.0", "v3.2.0"))
        assertFalse(InAppUpdateManager.isVersionSkipped("v3.2.0", null))

        assertNull(InAppUpdateManager.computeDownloadFraction(100L, -1L))
        assertEquals(0.5f, InAppUpdateManager.computeDownloadFraction(500L, 1000L)!!, 0.001f)
        assertEquals(1.0f, InAppUpdateManager.computeDownloadFraction(1500L, 1000L)!!, 0.001f)

        assertTrue(InAppUpdateManager.hasValidApkZipHeader(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14)))
        assertFalse(InAppUpdateManager.hasValidApkZipHeader(byteArrayOf(0x3C, 0x68, 0x74, 0x6D)))
        assertFalse(InAppUpdateManager.hasValidApkZipHeader(byteArrayOf(0x50, 0x4B)))

        assertEquals("2026-12-28", InAppUpdateManager.formatPublishDate("2026-12-28T18:30:00Z"))
        assertNull(InAppUpdateManager.formatPublishDate(""))
    }

    @Test
    fun tweetContentType_classifiesDistinctLayoutsForRecyclerEfficiency() {
        val base = Tweet(id = "1", author = sampleUser("1"), text = "hello")
        assertEquals("tweet_text", tweetContentType(base))

        val photo = base.copy(media = listOf(MediaAttachment(id = "m1", type = MediaType.PHOTO, url = "https://img/1.jpg")))
        assertEquals("tweet_photo", tweetContentType(photo))

        val gallery = base.copy(
            media = listOf(
                MediaAttachment(id = "m1", type = MediaType.PHOTO, url = "https://img/1.jpg"),
                MediaAttachment(id = "m2", type = MediaType.PHOTO, url = "https://img/2.jpg"),
            ),
        )
        assertEquals("tweet_gallery", tweetContentType(gallery))

        val video = base.copy(media = listOf(MediaAttachment(id = "v1", type = MediaType.VIDEO, url = "https://img/v.jpg", videoUrl = "https://vid/1.mp4")))
        assertEquals("tweet_video", tweetContentType(video))

        val poll = base.copy(poll = Poll(cardUri = "card://1", choices = listOf(PollChoice(1, "Yes", 10))))
        assertEquals("tweet_poll", tweetContentType(poll))

        val quote = base.copy(quotedTweet = QuotedTweet(id = "q1", text = "quoted"))
        assertEquals("tweet_quote", tweetContentType(quote))

        val link = base.copy(linkPreview = LinkPreview(url = "https://example.com", title = "Example", domain = "example.com"))
        assertEquals("tweet_link", tweetContentType(link))

        val article = base.copy(article = XArticle(id = "a1", title = "Deep dive"))
        assertEquals("tweet_article", tweetContentType(article))
    }

    @Test
    fun computePrefetchUrls_prefetchesLookaheadWindowAndRespectsDataSaver() {
        val tweets = (0..6).map { i ->
            Tweet(
                id = "t$i",
                author = sampleUser("$i", avatar = "https://pbs.twimg.com/avatar_$i.jpg"),
                text = "Post $i",
                media = listOf(
                    MediaAttachment(id = "m$i", type = MediaType.PHOTO, url = "https://pbs.twimg.com/media_$i.jpg"),
                ),
            )
        }

        val normal = computePrefetchUrls(tweets, lastVisibleIndex = 1, lookahead = 3, dataSaver = false)
        assertEquals(
            listOf(
                "https://pbs.twimg.com/avatar_2.jpg",
                "https://pbs.twimg.com/media_2.jpg",
                "https://pbs.twimg.com/avatar_3.jpg",
                "https://pbs.twimg.com/media_3.jpg",
                "https://pbs.twimg.com/avatar_4.jpg",
                "https://pbs.twimg.com/media_4.jpg",
            ),
            normal,
        )

        val saved = computePrefetchUrls(tweets, lastVisibleIndex = 1, lookahead = 3, dataSaver = true)
        assertEquals(
            listOf(
                "https://pbs.twimg.com/avatar_2.jpg",
                "https://pbs.twimg.com/avatar_3.jpg",
                "https://pbs.twimg.com/avatar_4.jpg",
            ),
            saved,
        )

        assertTrue(computePrefetchUrls(tweets, lastVisibleIndex = 6, lookahead = 3, dataSaver = false).isEmpty())
    }

    @Test
    fun parseReleaseNotes_trimsDownloadsFooterAndCleansMarkdown() {
        val generatedMarkdown = """
            ## Highlights
            Faster scrolling and automatic release notes.

            ### New Features
            - Add **commit-grouped** release notes ([`a1b2c3d`](https://github.com/Muneeb1195/IlayX/commit/a1b2c3d))
            - Support `arm64-v8a` APK size previews ([PR #42](https://github.com/Muneeb1195/IlayX/pull/42))

            ### Bug Fixes
            - Fix thread reply crash (`deadbee`)

            <!-- ilay-downloads -->
            ---

            ### Downloads
            | ABI | File | Size | Best For |
            | --- | --- | ---: | --- |
            | **`arm64-v8a`** | `Ilay-for-X-v3.2.0-arm64-v8a.apk` | 18.5 MB | Modern devices |

            **Full Changelog**: https://github.com/Muneeb1195/IlayX/compare/v3.1.0...v3.2.0
        """.trimIndent()

        val sections = InAppUpdateManager.parseReleaseNotes(generatedMarkdown)
        assertEquals(3, sections.size)

        assertEquals("Highlights", sections[0].heading)
        assertEquals(listOf("Faster scrolling and automatic release notes."), sections[0].items)

        assertEquals("New Features", sections[1].heading)
        assertEquals(
            listOf(
                "Add commit-grouped release notes",
                "Support arm64-v8a APK size previews (PR #42)",
            ),
            sections[1].items,
        )

        assertEquals("Bug Fixes", sections[2].heading)
        assertEquals(listOf("Fix thread reply crash"), sections[2].items)
    }

    @Test
    fun parseReleaseNotes_handlesManualLegacyDownloadsOnlyBodySafely() {
        val legacyDownloadsOnly = """
            ### Downloads
            - **`arm64-v8a`** — Recommended
        """.trimIndent()
        assertTrue(InAppUpdateManager.parseReleaseNotes(legacyDownloadsOnly).isEmpty())
    }
}
