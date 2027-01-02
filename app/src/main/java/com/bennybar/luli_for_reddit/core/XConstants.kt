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

    /** Current 2027-01-02 live X web GraphQL queryId defaults; auto-refreshed live from x.com bundles & XHiddenBrowser. */
    val DEFAULT_QUERY_IDS: Map<String, String> = mapOf(
        // Home timelines
        "HomeTimeline" to "gAjp1FPX2H4BOg7InW6LUA",
        "HomeLatestTimeline" to "wMAJeFu5zFKGqVJYUtf1KA",
        // Tweet & Thread detail
        "TweetDetail" to "lAupyVZsL-_LtGuRfwzAaQ",
        "TweetResultByRestId" to "U8lc5aomF5krJzZ9vJ9wxg",
        // User profile & timelines
        "Viewer" to "TpQxQtWMTMnIAMPlMGMqNw",
        "UserByScreenName" to "AMIBMjtxEEATh4z8V9GtRg",
        "UserByRestId" to "mxaYWwt52eAb6OAzYHMVzg",
        "UserTweets" to "mN2hRhHZqFTDnh7vOo1O7A",
        "UserTweetsAndReplies" to "JttRpZ1SFc67ffAiIdivOw",
        "UserMedia" to "o3AFZstutfMe1EMu7T_Rqg",
        "UserHighlightsTweets" to "j7E8uutJpI4SGW0nCl-h3g",
        "Likes" to "T3d9dQSqYsXq277yhUgNJQ",
        "Following" to "28TzLNUpOoduwH1w8n3vlw",
        "Followers" to "RE3xM4v1QcKYtlhEEcEuig",
        // Bookmarks & Search
        "Bookmarks" to "-o3LMml9J5Q8INq3-2dxlw",
        "BookmarkFoldersSlice" to "i78YDd0Tza-dV4SYs58kRg",
        "BookmarkFolderTimeline" to "IBPR7BliC4dF-i_sAv8c8A",
        "createBookmarkFolder" to "6Xxqpq8TM_CREYiuof_h5w",
        "bookmarkTweetToFolder" to "4KHZvvNbHNf07bsgnL9gWA",
        "RemoveTweetFromBookmarkFolder" to "2Qbj9XZvtUvyJB4gFwWfaA",
        "DeleteBookmarkFolder" to "2UTTsO-6zs93XqlEUZPsSg",
        "EditBookmarkFolder" to "a6kPp1cS1Dgbsjhapz1PNw",
        "SearchTimeline" to "sWZ1gDRWJeyq091NSuyu8A",
        // Lists
        "ListLatestTweetsTimeline" to "7yT614JXCjkdG42WhigQ6A",
        "ListsManagementPageTimeline" to "-FupKF05Ug3TnndpCupGbQ",
        "CreateList" to "zdGzorOEOslDL4XEbe2INw",
        "DeleteList" to "UnN9Th1BDbeLjpgjGSpL3Q",
        "ListAddMember" to "-Kf1YVC1rNKkPvPFk7YXZw",
        "ListRemoveMember" to "_2o1-wSMWGFSi5HUscn1Hw",
        // Communities
        "CommunityTweetsTimeline" to "vg996pAgb55qJhjvxOu18g",
        "CommunityQuery" to "-ElI1vg3dYbttVMhBhGdLw",
        "CommunitiesFetchOneQuery" to "WP5rIK_ORn3JzCDlDzC1Cg",
        "CommunitiesMainPageTimeline" to "bOf38Oa42nBd_U24yJNd2w",
        "CommunitiesExploreTimeline" to "KmejGPdsCh3mIiG5_-DPBA",
        "CommunitiesRankedTimeline" to "Qgpb4qZukC6zZnJ7Po3GAw",
        "CommunitiesMembershipsSlice" to "8-kNxc96lbqWqGPNyRkTVA",
        "CommunitiesMembershipsTimeline" to "_C_LBOOkiibB3ruX40FrCw",
        "JoinCommunity" to "3jItWhb1PKC9lute3hWWXA",
        "LeaveCommunity" to "0qehtlwzUschfhKTAv0lKQ",
        // Mutations
        "FavoriteTweet" to "lI07N6Otwv1PhnEgXILM7A",
        "UnfavoriteTweet" to "ZYKSe-w7KEslx3JhSIk5LA",
        "CreateRetweet" to "mbRO74GrOvSfRcJnlMapnQ",
        "DeleteRetweet" to "ZyZigVsNiFO6v1dEks1eWg",
        "CreateBookmark" to "aoDbu3RHznuiSkQ9aNM67Q",
        "DeleteBookmark" to "Wlmlj2-xzyS1GN3a6cj-mQ",
        "CreateTweet" to "XDnXQiTvqHPuGYj-cyt0dQ",
        "DeleteTweet" to "nxpZCY2K-I6QoFHAHeojFQ",
    )

    /** Exact 43 live feature flags required by X's timeline GraphQL operations. */
    const val DEFAULT_FEATURES_JSON =
        """{"rweb_video_screen_enabled":false,"rweb_cashtags_enabled":true,"responsive_web_jetfuel_supplementary_frame_enabled":false,"profile_label_improvements_pcf_label_in_post_enabled":true,"responsive_web_profile_redirect_enabled":true,"rweb_tipjar_consumption_enabled":false,"verified_phone_label_enabled":false,"creator_subscriptions_tweet_preview_api_enabled":true,"responsive_web_graphql_timeline_navigation_enabled":true,"premium_content_api_read_enabled":false,"communities_web_enable_tweet_community_results_fetch":true,"c9s_tweet_anatomy_moderator_badge_enabled":true,"responsive_web_grok_analyze_button_fetch_trends_enabled":false,"responsive_web_grok_analyze_post_followups_enabled":false,"rweb_cashtags_composer_attachment_enabled":true,"responsive_web_jetfuel_frame":true,"rweb_sports_post_context_enabled":true,"x_elections_post_context_enabled":true,"responsive_web_grok_share_attachment_enabled":true,"responsive_web_grok_annotations_enabled":true,"articles_preview_enabled":true,"responsive_web_edit_tweet_api_enabled":true,"rweb_conversational_replies_downvote_enabled":false,"graphql_is_translatable_rweb_tweet_is_translatable_enabled":true,"view_counts_everywhere_api_enabled":true,"longform_notetweets_consumption_enabled":true,"responsive_web_twitter_article_tweet_consumption_enabled":true,"content_disclosure_indicator_enabled":true,"content_disclosure_ai_generated_indicator_enabled":true,"responsive_web_grok_show_grok_translated_post":true,"responsive_web_grok_analysis_button_from_backend":true,"post_ctas_fetch_enabled":false,"freedom_of_speech_not_reach_fetch_enabled":true,"standardized_nudges_misinfo":true,"tweet_with_visibility_results_prefer_gql_limited_actions_policy_enabled":true,"longform_notetweets_rich_text_read_enabled":true,"longform_notetweets_inline_media_enabled":false,"responsive_web_nested_quote_preview_enabled":true,"responsive_web_grok_image_annotation_enabled":true,"responsive_web_grok_imagine_annotation_enabled":true,"responsive_web_made_on_x_label_enabled":false,"responsive_web_grok_community_note_auto_translation_is_enabled":true,"responsive_web_enhance_cards_enabled":false}"""

    /** 5 feature flags required by CreateList, ListAddMember, ListRemoveMember, CommunitiesMembershipsSlice, JoinCommunity, LeaveCommunity. */
    const val BASIC_USER_FEATURES_JSON =
        """{"profile_label_improvements_pcf_label_in_post_enabled":true,"responsive_web_profile_redirect_enabled":true,"rweb_tipjar_consumption_enabled":false,"verified_phone_label_enabled":false,"responsive_web_graphql_timeline_navigation_enabled":true}"""

    /** 7 feature flags required by Viewer. */
    const val VIEWER_FEATURES_JSON =
        """{"subscriptions_upsells_api_enabled":false,"profile_label_improvements_pcf_label_in_post_enabled":true,"responsive_web_profile_redirect_enabled":true,"rweb_tipjar_consumption_enabled":false,"verified_phone_label_enabled":false,"creator_subscriptions_tweet_preview_api_enabled":true,"responsive_web_graphql_timeline_navigation_enabled":true}"""

    /** 12 feature flags required by UserByScreenName. */
    const val USER_BY_SCREEN_NAME_FEATURES_JSON =
        """{"hidden_profile_subscriptions_enabled":true,"profile_label_improvements_pcf_label_in_post_enabled":true,"responsive_web_profile_redirect_enabled":true,"rweb_tipjar_consumption_enabled":false,"verified_phone_label_enabled":false,"subscriptions_verification_info_is_identity_verified_enabled":true,"subscriptions_verification_info_verified_since_enabled":true,"highlights_tweets_tab_ui_enabled":true,"responsive_web_twitter_article_notes_tab_enabled":true,"subscriptions_feature_can_gift_premium":false,"creator_subscriptions_tweet_preview_api_enabled":true,"responsive_web_graphql_timeline_navigation_enabled":true}"""

    /** 10 feature flags required by UserByRestId. */
    const val USER_BY_REST_ID_FEATURES_JSON =
        """{"hidden_profile_subscriptions_enabled":true,"profile_label_improvements_pcf_label_in_post_enabled":true,"responsive_web_profile_redirect_enabled":true,"rweb_tipjar_consumption_enabled":false,"verified_phone_label_enabled":false,"highlights_tweets_tab_ui_enabled":true,"responsive_web_twitter_article_notes_tab_enabled":true,"subscriptions_feature_can_gift_premium":false,"creator_subscriptions_tweet_preview_api_enabled":true,"responsive_web_graphql_timeline_navigation_enabled":true}"""

    /** 39 feature flags required by CreateTweet. */
    const val CREATE_TWEET_FEATURES_JSON =
        """{"rweb_cashtags_enabled":true,"profile_label_improvements_pcf_label_in_post_enabled":true,"responsive_web_profile_redirect_enabled":true,"rweb_tipjar_consumption_enabled":false,"verified_phone_label_enabled":false,"creator_subscriptions_tweet_preview_api_enabled":true,"responsive_web_graphql_timeline_navigation_enabled":true,"premium_content_api_read_enabled":false,"communities_web_enable_tweet_community_results_fetch":true,"c9s_tweet_anatomy_moderator_badge_enabled":true,"responsive_web_grok_analyze_button_fetch_trends_enabled":false,"responsive_web_grok_analyze_post_followups_enabled":false,"rweb_cashtags_composer_attachment_enabled":true,"responsive_web_jetfuel_frame":true,"rweb_sports_post_context_enabled":true,"x_elections_post_context_enabled":true,"responsive_web_grok_share_attachment_enabled":true,"responsive_web_grok_annotations_enabled":true,"responsive_web_edit_tweet_api_enabled":true,"rweb_conversational_replies_downvote_enabled":false,"graphql_is_translatable_rweb_tweet_is_translatable_enabled":true,"view_counts_everywhere_api_enabled":true,"longform_notetweets_consumption_enabled":true,"responsive_web_twitter_article_tweet_consumption_enabled":true,"content_disclosure_indicator_enabled":true,"content_disclosure_ai_generated_indicator_enabled":true,"responsive_web_grok_show_grok_translated_post":true,"responsive_web_grok_analysis_button_from_backend":true,"post_ctas_fetch_enabled":false,"freedom_of_speech_not_reach_fetch_enabled":true,"standardized_nudges_misinfo":true,"tweet_with_visibility_results_prefer_gql_limited_actions_policy_enabled":true,"longform_notetweets_rich_text_read_enabled":true,"longform_notetweets_inline_media_enabled":false,"responsive_web_nested_quote_preview_enabled":true,"responsive_web_grok_image_annotation_enabled":true,"responsive_web_grok_imagine_annotation_enabled":true,"responsive_web_made_on_x_label_enabled":false,"responsive_web_grok_community_note_auto_translation_is_enabled":true}"""

    /** 40 feature flags required by TweetResultByRestId. */
    const val TWEET_BY_REST_ID_FEATURES_JSON =
        """{"rweb_cashtags_enabled":true,"profile_label_improvements_pcf_label_in_post_enabled":true,"responsive_web_profile_redirect_enabled":true,"rweb_tipjar_consumption_enabled":false,"verified_phone_label_enabled":false,"creator_subscriptions_tweet_preview_api_enabled":true,"responsive_web_graphql_timeline_navigation_enabled":true,"premium_content_api_read_enabled":false,"communities_web_enable_tweet_community_results_fetch":true,"c9s_tweet_anatomy_moderator_badge_enabled":true,"responsive_web_grok_analyze_button_fetch_trends_enabled":false,"responsive_web_grok_analyze_post_followups_enabled":false,"rweb_cashtags_composer_attachment_enabled":true,"responsive_web_jetfuel_frame":true,"rweb_sports_post_context_enabled":true,"x_elections_post_context_enabled":true,"responsive_web_grok_share_attachment_enabled":true,"responsive_web_grok_annotations_enabled":true,"articles_preview_enabled":true,"responsive_web_edit_tweet_api_enabled":true,"rweb_conversational_replies_downvote_enabled":false,"graphql_is_translatable_rweb_tweet_is_translatable_enabled":true,"view_counts_everywhere_api_enabled":true,"longform_notetweets_consumption_enabled":true,"responsive_web_twitter_article_tweet_consumption_enabled":true,"content_disclosure_indicator_enabled":true,"content_disclosure_ai_generated_indicator_enabled":true,"responsive_web_grok_show_grok_translated_post":true,"responsive_web_grok_analysis_button_from_backend":true,"post_ctas_fetch_enabled":false,"freedom_of_speech_not_reach_fetch_enabled":true,"standardized_nudges_misinfo":true,"tweet_with_visibility_results_prefer_gql_limited_actions_policy_enabled":true,"longform_notetweets_rich_text_read_enabled":true,"longform_notetweets_inline_media_enabled":false,"responsive_web_nested_quote_preview_enabled":true,"responsive_web_grok_image_annotation_enabled":true,"responsive_web_grok_imagine_annotation_enabled":true,"responsive_web_made_on_x_label_enabled":false,"responsive_web_grok_community_note_auto_translation_is_enabled":true}"""

    /** Operation-scoped default `features` JSON matching live X GraphQL metadata. */
    fun defaultFeaturesFor(operationName: String): String = when (operationName) {
        "FavoriteTweet", "UnfavoriteTweet",
        "CreateRetweet", "DeleteRetweet",
        "CreateBookmark", "DeleteBookmark",
        "DeleteTweet", "DeleteList",
        "CommunityQuery", "CommunitiesFetchOneQuery",
        "BookmarkFoldersSlice",
        "createBookmarkFolder", "bookmarkTweetToFolder",
        "RemoveTweetFromBookmarkFolder", "DeleteBookmarkFolder", "EditBookmarkFolder",
        -> "{}"
        "CreateList", "ListAddMember", "ListRemoveMember",
        "CommunitiesMembershipsSlice", "JoinCommunity", "LeaveCommunity",
        -> BASIC_USER_FEATURES_JSON
        "Viewer" -> VIEWER_FEATURES_JSON
        "UserByScreenName" -> USER_BY_SCREEN_NAME_FEATURES_JSON
        "UserByRestId" -> USER_BY_REST_ID_FEATURES_JSON
        "CreateTweet" -> CREATE_TWEET_FEATURES_JSON
        "TweetResultByRestId" -> TWEET_BY_REST_ID_FEATURES_JSON
        else -> DEFAULT_FEATURES_JSON
    }

    /** Ranked operation candidates for X endpoints that rotate names across web deploys. */
    val PROFILE_REPLIES_CANDIDATES: List<String> = listOf(
        "UserTweetsAndReplies",
    )

    val COMMUNITIES_JOINED_CANDIDATES: List<String> = listOf(
        "CommunitiesMembershipsSlice",
        "CommunitiesMembershipsTimeline",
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
    )

    /** Operation-specific `fieldToggles` required for X Articles, auxiliary user fields, etc. */
    fun fieldTogglesFor(operationName: String): String? = when (operationName) {
        "TweetDetail", "TweetResultByRestId" ->
            """{"withArticleRichContentState":true,"withArticlePlainText":false,"withGrokAnalyze":false,"withDisallowedReplyControls":false}"""
        "UserTweets", "UserTweetsAndReplies", "UserMedia", "UserHighlightsTweets", "Likes",
        "HomeTimeline", "HomeLatestTimeline", "Bookmarks", "BookmarkFolderTimeline", "SearchTimeline",
        "Following", "Followers",
        "ListLatestTweetsTimeline", "ListsManagementPageTimeline",
        "CommunityTweetsTimeline", "CommunitiesExploreTimeline", "CommunitiesRankedTimeline",
        "CommunitiesMainPageTimeline", "CommunitiesMembershipsTimeline",
        -> """{"withArticlePlainText":false}"""
        "UserByScreenName", "UserByRestId", "Viewer" ->
            """{"withAuxiliaryUserLabels":true}"""
        else -> null
    }
}
