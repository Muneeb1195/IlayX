package com.bennybar.luli_for_reddit.core

/**
 * Central first-party X (Twitter) web protocol constants: endpoints, bearer token,
 * desktop/mobile user agents, default GraphQL operation hashes, feature flags, and field toggles.
 */
object XConstants {
    val APP_VERSION: String get() = com.bennybar.luli_for_reddit.BuildConfig.VERSION_NAME
    const val BASE_URL = "https://x.com"
    const val API_BASE = "https://x.com/i/api"
    const val UPLOAD_URL = "https://upload.x.com/i/media/upload.json"
    const val CAPI_POLL_URL = "https://caps.x.com/v2/capi/passthrough/1"
    const val LOGIN_URL = "https://x.com/i/flow/login"
    const val LOGIN_FALLBACK_URL = "https://x.com/login"
    const val HOME_URL = "https://x.com/home"
    const val ACCOUNT_SETTINGS_URL = "https://x.com/settings/account"
    const val GUEST_ACTIVATE_URL = "https://api.x.com/1.1/guest/activate.json"

    /** X's public first-party web client bearer token (embedded in x.com main.js). */
    const val WEB_BEARER_TOKEN =
        "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA"

    /** Desktop Chrome UA matching X's web client bundle expectations. */
    const val WEB_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36"

    const val DESKTOP_USER_AGENT = WEB_USER_AGENT

    /** Mobile Chrome UA for interactive WebView sign-in and account pages. */
    const val MOBILE_WEB_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Mobile Safari/537.36"

    /** Current 2026 X web GraphQL queryId defaults; auto-refreshed live from x.com bundles & XHiddenBrowser. */
    val DEFAULT_QUERY_IDS: Map<String, String> = mapOf(
        // Home timelines
        "HomeTimeline" to "c-CzHF1LboFilMpsx4ZCrQ",
        "HomeLatestTimeline" to "zhX91MhJ6mSk7B8e6pX6Gg",
        // Tweet & Thread detail
        "TweetDetail" to "nBS-WpgA6ZG0CyNHD517Sg",
        "TweetResultByRestId" to "zAz9764BcLZOJ0JU2wrd1A",
        // User profile & timelines
        "Viewer" to "k3027HkuTDZoVeJLN7yoSQ",
        "UserByScreenName" to "xmU6X_CKVnQ5lSrCbAmJsg",
        "UserByRestId" to "tDlaNbHIz7-5e1p8-iQ1YQ",
        "UserTweets" to "QWF3SzpHmykQHsQMixG0cg",
        "UserTweetsAndReplies" to "bt4IlYidHArbGf5dFeFXtw",
        "UserMedia" to "cEjpJXA15Ok78yO4TUQPeQ",
        "UserHighlightsTweets" to "t6_qM_8hR4sN2vK5wL9pQx",
        "Likes" to "l6iN0J7k3sP5rU8wX2zV1A",
        "Following" to "iSicc7LrzWGBgDPL0tM_TQ",
        "Followers" to "rRXFSG5vR6drKr5M37YOTw",
        // Bookmarks & Search
        "Bookmarks" to "fjf5b5Lu82lYMSBRhppK2g",
        "SearchTimeline" to "M1jEez78PEfVfbQLvlWMvQ",
        // Lists
        "ListLatestTweetsTimeline" to "2tLOJWwGuSzejMTYItbSDw",
        "ListsManagementPageTimeline" to "oJzDnoFH4Jd00gNaossiQQ",
        "CreateList" to "hQGxW8sB7kY2mP4rT9vN1A",
        "DeleteList" to "UnN9Th1BDbeLjpgjGSpL3Q",
        "ListAddMember" to "lLNsL7mW6gP8vR4kX9zJ2Q",
        "ListRemoveMember" to "cvDFnM2xR5tL8pQ1vW3kZA",
        // Communities
        "CommunityTweetsTimeline" to "3X0g8K2nR4pL9vM5tW1qZA",
        "CommunityQuery" to "lR8f2M4nK9pT5vW1xY3qBA",
        "CommunitiesMainPageTimeline" to "35hmoaT3YKhWrsmfwRracg",
        "JoinCommunity" to "b9M4nK7pT2vW5xY8qZ1rDA",
        "LeaveCommunity" to "d7K2mP5nR9tL4xW8qZ3bEA",
        // Mutations
        "FavoriteTweet" to "lI07N6Otwv1PhnEgXILM7A",
        "UnfavoriteTweet" to "ZYKSe-w7KEslx3Jh4ea50w",
        "CreateRetweet" to "ojPdsZsimiJrUGLR1sjUtA",
        "DeleteRetweet" to "iQtK4dl5hBmXewYZuEOKVw",
        "CreateBookmark" to "aoDbu3RHznuiSkQ9aNM67Q",
        "DeleteBookmark" to "Wlmlj2-xzyS1GN3a6cj-mQ",
        "CreateTweet" to "SiM_cAu83R0wnrpmKQQSEw",
        "DeleteTweet" to "VaenaVgh5q5ih7kvyVjgtg",
    )

    /** Comprehensive feature flags covering X's 2025/2026 GraphQL schema. */
    const val DEFAULT_FEATURES_JSON =
        """{"rweb_tipjar_consumption_enabled":true,"responsive_web_graphql_exclude_directive_enabled":true,"verified_phone_label_enabled":false,"creator_subscriptions_tweet_preview_api_enabled":true,"responsive_web_graphql_timeline_navigation_enabled":true,"responsive_web_graphql_skip_user_profile_image_extensions_enabled":false,"communities_web_enable_tweet_community_results_fetch":true,"c9s_tweet_anatomy_moderator_badge_enabled":true,"articles_preview_enabled":true,"responsive_web_edit_tweet_api_enabled":true,"graphql_is_translatable_rweb_tweet_is_translatable_enabled":true,"view_counts_everywhere_api_enabled":true,"longform_notetweets_consumption_enabled":true,"responsive_web_twitter_article_tweet_consumption_enabled":true,"tweet_awards_web_tipping_enabled":false,"creator_subscriptions_quote_tweet_preview_enabled":false,"freedom_of_speech_not_reach_fetch_enabled":true,"standardized_nudges_misinfo":true,"tweet_with_visibility_results_prefer_gql_limited_actions_policy_enabled":true,"rweb_video_timestamps_enabled":true,"longform_notetweets_rich_text_read_enabled":true,"longform_notetweets_inline_media_enabled":true,"responsive_web_enhance_cards_enabled":false,"responsive_web_grok_analyze_button_fetch_trends_enabled":false,"responsive_web_grok_analyze_post_followups_enabled":false,"responsive_web_grok_share_attachment_enabled":false,"responsive_web_jetfuel_frame":false,"rweb_video_screen_enabled":false,"profile_label_improvements_pcf_label_in_post_enabled":true,"premium_content_api_read_enabled":false,"responsive_web_twitter_article_notes_tab_enabled":true,"hidden_profile_subscriptions_enabled":true,"highlights_tweets_tab_ui_enabled":true,"subscriptions_verification_info_is_identity_verified_enabled":true,"subscriptions_verification_info_verified_since_enabled":true,"responsive_web_media_download_video_enabled":false,"rweb_lists_timeline_redesign_enabled":true}"""

    /** Ranked operation candidates for X endpoints that rotate names across web deploys. */
    val PROFILE_REPLIES_CANDIDATES: List<String> = listOf(
        "UserTweetsAndReplies",
    )

    val COMMUNITIES_JOINED_CANDIDATES: List<String> = listOf(
        "CommunitiesMembershipsSlice",
        "UserCommunities",
        "CommunitiesTabBar",
        "CommunitiesMainPageTimeline",
    )

    val COMMUNITIES_EXPLORE_CANDIDATES: List<String> = listOf(
        "CommunitiesExploreTimeline",
        "CommunitiesRankedTimeline",
        "CommunitiesMainPageTimeline",
    )

    val COMMUNITY_DETAIL_CANDIDATES: List<String> = listOf(
        "CommunitiesFetchOneQuery",
        "CommunityQuery",
    )

    val COMMUNITY_TWEETS_CANDIDATES: List<String> = listOf(
        "CommunityTweetsTimeline",
        "CommunityRankedTimeline",
    )

    /** Operation-specific `fieldToggles` required for X Articles, auxiliary user fields, etc. */
    fun fieldTogglesFor(operationName: String): String? = when (operationName) {
        "TweetDetail", "TweetResultByRestId" ->
            """{"withArticleRichContentState":true,"withArticlePlainText":false,"withGrokAnalyze":false,"withDisallowedReplyControls":false}"""
        "UserTweets", "UserTweetsAndReplies", "UserMedia", "UserHighlightsTweets", "Likes",
        "HomeTimeline", "HomeLatestTimeline", "Bookmarks", "SearchTimeline",
        "ListLatestTweetsTimeline", "CommunityTweetsTimeline", "CommunityRankedTimeline",
        "CommunitiesExploreTimeline", "CommunitiesRankedTimeline", "CommunitiesMainPageTimeline",
        -> """{"withArticlePlainText":false}"""
        "UserByScreenName", "UserByRestId" ->
            """{"withAuxiliaryUserLabels":true}"""
        else -> null
    }
}
