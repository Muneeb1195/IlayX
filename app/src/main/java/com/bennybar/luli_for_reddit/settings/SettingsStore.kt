package com.bennybar.luli_for_reddit.settings

import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.feature.post.SummaryPrompt
import com.bennybar.luli_for_reddit.feature.post.SummaryPrompts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

class SettingsStore(private val p: Prefs) {
    private val _state = MutableStateFlow(load())
    val state: StateFlow<Settings> = _state
    val value: Settings get() = _state.value

    private fun load(): Settings {
        val d = Settings()
        fun b(k: String, def: Boolean) = p.getBool(k) ?: def
        fun <E : Enum<E>> idx(values: Array<E>, k: String, def: E): E =
            p.getInt(k)?.let { values.getOrNull(it) } ?: def
        return Settings(
            themeMode = idx(ThemeMode.entries.toTypedArray(), "themeMode", d.themeMode),
            amoled = b("amoled", d.amoled),
            useDynamicColor = b("useDynamicColor", d.useDynamicColor),
            paletteStyle = idx(PaletteStyle.entries.toTypedArray(), "paletteStyle", d.paletteStyle),
            appFont = AppFont.parse(p.getString("appFont"), d.appFont),
            seedColor = p.getLong("seedColor")?.and(0xFFFFFFFFL) ?: d.seedColor,
            customSeedColor = p.getLong("customSeedColor")?.and(0xFFFFFFFFL),
            separateDarkColors = b("separateDarkColors", d.separateDarkColors),
            darkUseDynamicColor = b("darkUseDynamicColor", d.darkUseDynamicColor),
            darkPaletteStyle = idx(PaletteStyle.entries.toTypedArray(), "darkPaletteStyle", d.darkPaletteStyle),
            darkSeedColor = p.getLong("darkSeedColor")?.and(0xFFFFFFFFL) ?: d.darkSeedColor,
            cornerRoundness = idx(CornerRoundness.entries.toTypedArray(), "cornerRoundness", d.cornerRoundness),
            commentCornerRoundness = idx(CornerRoundness.entries.toTypedArray(), "commentCornerRoundness", d.commentCornerRoundness),
            postDisplay = PostDisplay.fromStored(p.getString("x_postDisplayName"), p.getInt("x_postDisplay")),
            miniThumbLeft = b("miniThumbLeft", d.miniThumbLeft),
            voteGlow = b("voteGlow", d.voteGlow),
            postTextLines = p.getInt("postTextLines") ?: d.postTextLines,
            postTitleWeight = p.getInt("postTitleWeight") ?: d.postTitleWeight,
            markReadOnScroll = b("markReadOnScroll", d.markReadOnScroll),
            hideReadPosts = b("hideReadPosts", d.hideReadPosts),
            commentStyle = idx(CommentStyle.entries.toTypedArray(), "commentStyle", d.commentStyle),
            commentTextScale = (p.getDouble("commentTextScale") ?: d.commentTextScale).coerceIn(0.8, 1.6),
            commentAvatars = b("commentAvatars", d.commentAvatars),
            tapToCollapse = b("tapToCollapse", d.tapToCollapse),
            collapseTopLevel = b("collapseTopLevel", d.collapseTopLevel),
            volumeKeyNavigation = b("volumeKeyNavigation", d.volumeKeyNavigation),
            swipeCommentStart = SwipeAction.parse(p.getString("x_swipeCommentStart"), d.swipeCommentStart),
            swipeCommentEnd = SwipeAction.parse(p.getString("x_swipeCommentEnd"), d.swipeCommentEnd),
            threadFabPosition = idx(ThreadFabPosition.entries.toTypedArray(), "threadFabPosition", d.threadFabPosition),
            threadButtonsHideOnScroll = b("threadButtonsHideOnScroll", d.threadButtonsHideOnScroll),
            browseMediaKind = idx(BrowseMediaKind.entries.toTypedArray(), "browseMediaKind", d.browseMediaKind),
            checkUpdates = b("checkUpdates", d.checkUpdates),
            installUpdatesInApp = b("installUpdatesInApp", d.installUpdatesInApp),
            headerHeight = idx(HeaderHeight.entries.toTypedArray(), "headerHeight", d.headerHeight),
            inAppBrowser = b("inAppBrowser", d.inAppBrowser),
            dataSaver = b("x_dataSaver", d.dataSaver),
            blurSensitive = b("x_blurSensitive", d.blurSensitive),
            swipeActions = b("swipeActions", d.swipeActions),
            swipePostStart = SwipeAction.parse(p.getString("x_swipePostStart"), d.swipePostStart),
            swipePostEnd = SwipeAction.parse(p.getString("x_swipePostEnd"), d.swipePostEnd),
            dimRead = b("x_dimRead", d.dimRead),
            dimReadTextOnly = b("dimReadTextOnly", d.dimReadTextOnly),
            trackHistory = b("trackHistory", d.trackHistory),
            saveSearchHistory = b("saveSearchHistory", d.saveSearchHistory),
            newPostsPill = b("newPostsPill", d.newPostsPill),
            showRecentlyVisited = b("showRecentlyVisited", d.showRecentlyVisited),
            appLock = b("appLock", d.appLock),
            defaultHomeFollowing = b("x_defaultHomeFollowing", d.defaultHomeFollowing),
            textScale = p.getDouble("textScale") ?: d.textScale,
            postTextScale = (p.getDouble("postTextScale") ?: d.postTextScale).coerceIn(0.8, 1.6),
            autoplayMedia = b("autoplayMedia", d.autoplayMedia),
            autoplayWifiOnly = b("autoplayWifiOnly", d.autoplayWifiOnly),
            autoplaySound = b("autoplaySound", d.autoplaySound),
            feedGalleryCarousel = b("feedGalleryCarousel", d.feedGalleryCarousel),
            viewerMuted = b("viewerMuted", d.viewerMuted),
            viewerControlsHidden = b("viewerControlsHidden", d.viewerControlsHidden),
            loopVideos = b("loopVideos", d.loopVideos),
            imageCacheMb = p.getInt("imageCacheMb") ?: d.imageCacheMb,
            videoCacheMb = p.getInt("videoCacheMb") ?: d.videoCacheMb,
            notifyInbox = b("notifyInbox", d.notifyInbox),
            inboxCheckMinutes = p.getInt("inboxCheckMinutes") ?: d.inboxCheckMinutes,
            homeFab = idx(HomeFab.entries.toTypedArray(), "x_homeFab", d.homeFab),
            fabHideOnScroll = b("fabHideOnScroll", d.fabHideOnScroll),
            navLabels = b("navLabels", d.navLabels),
            navStyle = (p.getInt("navStyle") ?: d.navStyle).coerceIn(0, 2),
            navOutline = b("navOutline", d.navOutline),
            backScrollsToTop = b("backScrollsToTop", d.backScrollsToTop),
            backLeavesApp = b("backLeavesApp", d.backLeavesApp),
            sideBarItems = SideBarItem.parse(p.getStringList(SideBarItem.PREFS_KEY)),
            exploreSections = ExploreSection.parse(p.getStringList(ExploreSection.PREFS_KEY)),
            autoTranslate = b("autoTranslate", d.autoTranslate),
            translateSecondLanguage = p.getString("translateSecondLanguage") ?: d.translateSecondLanguage,
            translateService = p.getString("translateService") ?: d.translateService,
            azureRegion = p.getString("azureRegion") ?: d.azureRegion,
            digestEnabled = b("x_digestEnabled", d.digestEnabled),
            digestSize = (p.getInt("digestSize") ?: d.digestSize).coerceIn(0, 2),
            digestAi = b("digestAi", d.digestAi),
            digestOverview = b("digestOverview", d.digestOverview),
            digestNotify = b("digestNotify", d.digestNotify),
            digestTime = (p.getInt("digestTime") ?: d.digestTime).coerceIn(0, 24 * 60 - 1),
            digestLanguage = p.getString("digestLanguage"),
            digestOrder = p.getInt("digestOrder") ?: d.digestOrder,
            digestShowRead = b("digestShowRead", d.digestShowRead),
            digestSwipe = b("digestSwipe", d.digestSwipe),
            aiModel = p.getString("aiModel") ?: d.aiModel,
            aiSummaryStyle = p.getInt("aiSummaryStyle") ?: d.aiSummaryStyle,
            aiPrompts = SummaryPrompts.parse(p.getString(SummaryPrompts.PREFS_KEY)),
            aiSummaryPrompt = p.getString(SummaryPrompts.SELECTED_KEY) ?: d.aiSummaryPrompt,
            aiSummaryLanguage = p.getString("aiSummaryLanguage") ?: d.aiSummaryLanguage,
            aiMaxChars = p.getInt("aiMaxChars") ?: d.aiMaxChars,
            aiUseCustomUrl = b("aiUseCustomUrl", d.aiUseCustomUrl),
            aiBaseUrl = p.getString("aiBaseUrl") ?: d.aiBaseUrl,
            appIcon = p.getString("appIcon") ?: d.appIcon,
            pinnedListIds = p.getStringList("x_pinnedListIds") ?: d.pinnedListIds,
            pinnedListNames = decodeStringMap(p.getString("x_pinnedListNames")),
            pinnedCommunityIds = p.getStringList("x_pinnedCommunityIds") ?: d.pinnedCommunityIds,
            pinnedCommunityNames = decodeStringMap(p.getString("x_pinnedCommunityNames")),
            showViewCounts = b("x_showViewCounts", d.showViewCounts),
            hidePromoted = b("x_hidePromoted", d.hidePromoted),
            preferXNativeTranslate = b("x_preferXNativeTranslate", d.preferXNativeTranslate),
            offlineCache = b("x_offlineCache", d.offlineCache),
        )
    }

    fun reload() {
        _state.value = load()
    }

    private inline fun set(block: (Settings) -> Settings) = _state.update(block)

    fun setThemeMode(v: ThemeMode) { p.setInt("themeMode", v.ordinal); set { it.copy(themeMode = v) } }
    fun setAmoled(v: Boolean) { p.setBool("amoled", v); set { it.copy(amoled = v) } }
    fun setUseDynamicColor(v: Boolean) { p.setBool("useDynamicColor", v); set { it.copy(useDynamicColor = v) } }
    fun setPaletteStyle(v: PaletteStyle) { p.setInt("paletteStyle", v.ordinal); set { it.copy(paletteStyle = v) } }
    fun setSeedColor(argb: Long) { p.setLong("seedColor", argb); set { it.copy(seedColor = argb) } }
    fun setCustomSeedColor(argb: Long) {
        p.setLong("customSeedColor", argb)
        set { it.copy(customSeedColor = argb) }
        setSeedColor(argb)
    }
    fun setSeparateDarkColors(v: Boolean) {
        if (v && p.getLong("darkSeedColor") == null) {
            val s = value
            setDarkUseDynamicColor(s.useDynamicColor)
            setDarkPaletteStyle(s.paletteStyle)
            setDarkSeedColor(s.seedColor)
        }
        p.setBool("separateDarkColors", v)
        set { it.copy(separateDarkColors = v) }
    }
    fun setDarkUseDynamicColor(v: Boolean) { p.setBool("darkUseDynamicColor", v); set { it.copy(darkUseDynamicColor = v) } }
    fun setDarkPaletteStyle(v: PaletteStyle) { p.setInt("darkPaletteStyle", v.ordinal); set { it.copy(darkPaletteStyle = v) } }
    fun setDarkSeedColor(argb: Long) { p.setLong("darkSeedColor", argb); set { it.copy(darkSeedColor = argb) } }
    fun setDarkCustomSeedColor(argb: Long) {
        p.setLong("customSeedColor", argb)
        set { it.copy(customSeedColor = argb) }
        setDarkSeedColor(argb)
    }
    fun setAppFont(v: AppFont) { p.setString("appFont", v.key); set { it.copy(appFont = v) } }
    fun setCornerRoundness(v: CornerRoundness) { p.setInt("cornerRoundness", v.ordinal); set { it.copy(cornerRoundness = v) } }
    fun setCommentCornerRoundness(v: CornerRoundness) { p.setInt("commentCornerRoundness", v.ordinal); set { it.copy(commentCornerRoundness = v) } }
    fun setPostDisplay(v: PostDisplay) {
        p.setString("x_postDisplayName", v.name)
        set { it.copy(postDisplay = v) }
    }
    fun setMiniThumbLeft(v: Boolean) { p.setBool("miniThumbLeft", v); set { it.copy(miniThumbLeft = v) } }
    fun setVoteGlow(v: Boolean) { p.setBool("voteGlow", v); set { it.copy(voteGlow = v) } }
    fun setPostTextLines(v: Int) { p.setInt("postTextLines", v); set { it.copy(postTextLines = v) } }
    fun setPostTitleWeight(v: Int) { p.setInt("postTitleWeight", v); set { it.copy(postTitleWeight = v) } }
    fun setMarkReadOnScroll(v: Boolean) { p.setBool("markReadOnScroll", v); set { it.copy(markReadOnScroll = v) } }
    fun setHideReadPosts(v: Boolean) { p.setBool("hideReadPosts", v); set { it.copy(hideReadPosts = v) } }
    fun setCommentStyle(v: CommentStyle) { p.setInt("commentStyle", v.ordinal); set { it.copy(commentStyle = v) } }
    fun setCommentTextScale(v: Double) { p.setDouble("commentTextScale", v); set { it.copy(commentTextScale = v) } }
    fun setCommentAvatars(v: Boolean) { p.setBool("commentAvatars", v); set { it.copy(commentAvatars = v) } }
    fun setTapToCollapse(v: Boolean) { p.setBool("tapToCollapse", v); set { it.copy(tapToCollapse = v) } }
    fun setCollapseTopLevel(v: Boolean) { p.setBool("collapseTopLevel", v); set { it.copy(collapseTopLevel = v) } }
    fun setVolumeKeyNavigation(v: Boolean) { p.setBool("volumeKeyNavigation", v); set { it.copy(volumeKeyNavigation = v) } }
    fun setThreadFabPosition(v: ThreadFabPosition) { p.setInt("threadFabPosition", v.ordinal); set { it.copy(threadFabPosition = v) } }
    fun setThreadButtonsHideOnScroll(v: Boolean) { p.setBool("threadButtonsHideOnScroll", v); set { it.copy(threadButtonsHideOnScroll = v) } }
    fun setBrowseMediaKind(v: BrowseMediaKind) { p.setInt("browseMediaKind", v.ordinal); set { it.copy(browseMediaKind = v) } }
    fun setCheckUpdates(v: Boolean) { p.setBool("checkUpdates", v); set { it.copy(checkUpdates = v) } }
    fun setInstallUpdatesInApp(v: Boolean) { p.setBool("installUpdatesInApp", v); set { it.copy(installUpdatesInApp = v) } }
    fun setDigestOrder(v: Int) { p.setInt("digestOrder", v); set { it.copy(digestOrder = v) } }
    fun setDigestShowRead(v: Boolean) { p.setBool("digestShowRead", v); set { it.copy(digestShowRead = v) } }
    fun setDigestSwipe(v: Boolean) { p.setBool("digestSwipe", v); set { it.copy(digestSwipe = v) } }
    fun setHeaderHeight(v: HeaderHeight) { p.setInt("headerHeight", v.ordinal); set { it.copy(headerHeight = v) } }
    fun setInAppBrowser(v: Boolean) { p.setBool("inAppBrowser", v); set { it.copy(inAppBrowser = v) } }
    fun setDataSaver(v: Boolean) { p.setBool("x_dataSaver", v); set { it.copy(dataSaver = v) } }
    fun setBlurSensitive(v: Boolean) { p.setBool("x_blurSensitive", v); set { it.copy(blurSensitive = v) } }
    fun setSwipeActions(v: Boolean) { p.setBool("swipeActions", v); set { it.copy(swipeActions = v) } }
    fun setSwipeAction(key: String, a: SwipeAction) {
        p.setString(key, a.key)
        set {
            when (key) {
                "x_swipePostStart" -> it.copy(swipePostStart = a)
                "x_swipePostEnd" -> it.copy(swipePostEnd = a)
                "x_swipeCommentStart" -> it.copy(swipeCommentStart = a)
                "x_swipeCommentEnd" -> it.copy(swipeCommentEnd = a)
                else -> it.copy(swipePostEnd = a)
            }
        }
    }
    fun setReadDim(v: ReadDim) {
        p.setBool("x_dimRead", v != ReadDim.OFF)
        if (v != ReadDim.OFF) p.setBool("dimReadTextOnly", v == ReadDim.TEXT)
        set { it.copy(dimRead = v != ReadDim.OFF, dimReadTextOnly = if (v == ReadDim.OFF) it.dimReadTextOnly else v == ReadDim.TEXT) }
    }
    fun setTrackHistory(v: Boolean) { p.setBool("trackHistory", v); set { it.copy(trackHistory = v) } }
    fun setSaveSearchHistory(v: Boolean) { p.setBool("saveSearchHistory", v); set { it.copy(saveSearchHistory = v) } }
    fun setNewPostsPill(v: Boolean) { p.setBool("newPostsPill", v); set { it.copy(newPostsPill = v) } }
    fun setShowRecentlyVisited(v: Boolean) { p.setBool("showRecentlyVisited", v); set { it.copy(showRecentlyVisited = v) } }
    fun setAppLock(v: Boolean) { p.setBool("appLock", v); set { it.copy(appLock = v) } }
    fun setDefaultHomeFollowing(v: Boolean) { p.setBool("x_defaultHomeFollowing", v); set { it.copy(defaultHomeFollowing = v) } }
    fun setTextScale(v: Double) { p.setDouble("textScale", v); set { it.copy(textScale = v) } }
    fun setPostTextScale(v: Double) { p.setDouble("postTextScale", v); set { it.copy(postTextScale = v) } }
    fun setAutoplayMedia(v: Boolean) { p.setBool("autoplayMedia", v); set { it.copy(autoplayMedia = v) } }
    fun setAutoplayMode(m: AutoplayMode) {
        setAutoplayMedia(m != AutoplayMode.OFF)
        if (m != AutoplayMode.OFF) {
            p.setBool("autoplayWifiOnly", m == AutoplayMode.WIFI)
            set { it.copy(autoplayWifiOnly = m == AutoplayMode.WIFI) }
        }
    }
    fun setAutoplaySound(v: Boolean) { p.setBool("autoplaySound", v); set { it.copy(autoplaySound = v) } }
    fun setFeedGalleryCarousel(v: Boolean) { p.setBool("feedGalleryCarousel", v); set { it.copy(feedGalleryCarousel = v) } }
    fun setViewerMuted(v: Boolean) { p.setBool("viewerMuted", v); set { it.copy(viewerMuted = v) } }
    fun setViewerControlsHidden(v: Boolean) { p.setBool("viewerControlsHidden", v); set { it.copy(viewerControlsHidden = v) } }
    fun setLoopVideos(v: Boolean) { p.setBool("loopVideos", v); set { it.copy(loopVideos = v) } }
    fun setImageCacheMb(v: Int) { p.setInt("imageCacheMb", v); set { it.copy(imageCacheMb = v) } }
    fun setVideoCacheMb(v: Int) { p.setInt("videoCacheMb", v); set { it.copy(videoCacheMb = v) } }
    fun setNotifyInbox(v: Boolean) { p.setBool("notifyInbox", v); set { it.copy(notifyInbox = v) } }
    fun setInboxCheckMinutes(v: Int) { p.setInt("inboxCheckMinutes", v); set { it.copy(inboxCheckMinutes = v) } }
    fun setHomeFab(v: HomeFab) { p.setInt("x_homeFab", v.ordinal); set { it.copy(homeFab = v) } }
    fun setFabHideOnScroll(v: Boolean) { p.setBool("fabHideOnScroll", v); set { it.copy(fabHideOnScroll = v) } }
    fun setNavLabels(v: Boolean) { p.setBool("navLabels", v); set { it.copy(navLabels = v) } }
    fun setNavStyle(v: Int) { p.setInt("navStyle", v); set { it.copy(navStyle = v) } }
    fun setNavOutline(v: Boolean) { p.setBool("navOutline", v); set { it.copy(navOutline = v) } }
    fun setBackScrollsToTop(v: Boolean) { p.setBool("backScrollsToTop", v); set { it.copy(backScrollsToTop = v) } }
    fun setBackLeavesApp(v: Boolean) { p.setBool("backLeavesApp", v); set { it.copy(backLeavesApp = v) } }
    fun setSideBarItems(entries: List<SideBarEntry>?) {
        if (entries == null) p.remove(SideBarItem.PREFS_KEY) else p.setStringList(SideBarItem.PREFS_KEY, SideBarItem.toPrefs(entries))
        set { it.copy(sideBarItems = SideBarItem.parse(entries?.let(SideBarItem::toPrefs))) }
    }
    fun setExploreSections(entries: List<ExploreEntry>?) {
        if (entries == null) p.remove(ExploreSection.PREFS_KEY) else p.setStringList(ExploreSection.PREFS_KEY, ExploreSection.toPrefs(entries))
        set { it.copy(exploreSections = ExploreSection.parse(entries?.let(ExploreSection::toPrefs))) }
    }
    fun setAutoTranslate(v: Boolean) { p.setBool("autoTranslate", v); set { it.copy(autoTranslate = v) } }
    fun setTranslateSecondLanguage(v: String) { p.setString("translateSecondLanguage", v); set { it.copy(translateSecondLanguage = v) } }
    fun setTranslateService(v: String) { p.setString("translateService", v); set { it.copy(translateService = v) } }
    fun setAzureRegion(v: String) { p.setString("azureRegion", v); set { it.copy(azureRegion = v) } }
    fun setDigestEnabled(v: Boolean) { p.setBool("x_digestEnabled", v); set { it.copy(digestEnabled = v) } }
    fun setDigestSize(v: Int) { p.setInt("digestSize", v); set { it.copy(digestSize = v) } }
    fun setDigestAi(v: Boolean) { p.setBool("digestAi", v); set { it.copy(digestAi = v) } }
    fun setDigestOverview(v: Boolean) { p.setBool("digestOverview", v); set { it.copy(digestOverview = v) } }
    fun setDigestNotify(v: Boolean) { p.setBool("digestNotify", v); set { it.copy(digestNotify = v) } }
    fun setDigestTime(v: Int) { p.setInt("digestTime", v); set { it.copy(digestTime = v) } }
    fun setDigestLanguage(v: String?) {
        if (v == null) p.remove("digestLanguage") else p.setString("digestLanguage", v)
        set { it.copy(digestLanguage = v) }
    }
    fun setAiModel(v: String) { p.setString("aiModel", v); set { it.copy(aiModel = v) } }
    fun setAiSummaryStyle(v: Int) {
        p.setInt("aiSummaryStyle", v)
        p.setString(SummaryPrompts.SELECTED_KEY, "")
        set { it.copy(aiSummaryStyle = v, aiSummaryPrompt = "") }
    }
    fun setAiSummaryPrompt(id: String) { p.setString(SummaryPrompts.SELECTED_KEY, id); set { it.copy(aiSummaryPrompt = id) } }
    fun setAiPrompts(v: List<SummaryPrompt>) {
        p.setString(SummaryPrompts.PREFS_KEY, SummaryPrompts.encode(v))
        val selected = value.aiSummaryPrompt
        if (selected.isNotEmpty() && v.none { it.id == selected }) p.setString(SummaryPrompts.SELECTED_KEY, "")
        set { s -> s.copy(aiPrompts = v, aiSummaryPrompt = if (v.any { it.id == s.aiSummaryPrompt }) s.aiSummaryPrompt else "") }
    }
    fun setAiSummaryLanguage(v: String) { p.setString("aiSummaryLanguage", v); set { it.copy(aiSummaryLanguage = v) } }
    fun setAiMaxChars(v: Int) { p.setInt("aiMaxChars", v); set { it.copy(aiMaxChars = v) } }
    fun setAiUseCustomUrl(v: Boolean) { p.setBool("aiUseCustomUrl", v); set { it.copy(aiUseCustomUrl = v) } }
    fun setAiBaseUrl(v: String) { p.setString("aiBaseUrl", v); set { it.copy(aiBaseUrl = v) } }
    fun setAppIcon(v: String) { p.setString("appIcon", v); set { it.copy(appIcon = v) } }

    fun togglePinnedList(id: String, name: String) {
        update {
            val currentlyPinned = id in pinnedListIds
            val ids = if (currentlyPinned) pinnedListIds - id else pinnedListIds + id
            val names = if (currentlyPinned) pinnedListNames - id else if (name.isNotBlank()) pinnedListNames + (id to name) else pinnedListNames
            copy(pinnedListIds = ids, pinnedListNames = names)
        }
    }

    fun togglePinnedCommunity(id: String, name: String) {
        update {
            val currentlyPinned = id in pinnedCommunityIds
            val ids = if (currentlyPinned) pinnedCommunityIds - id else pinnedCommunityIds + id
            val names = if (currentlyPinned) pinnedCommunityNames - id else if (name.isNotBlank()) pinnedCommunityNames + (id to name) else pinnedCommunityNames
            copy(pinnedCommunityIds = ids, pinnedCommunityNames = names)
        }
    }

    private fun decodeStringMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val map = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k)
                if (v.isNotBlank()) map[k] = v
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun encodeStringMap(map: Map<String, String>): String {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        return obj.toString()
    }

    /** Updates settings via a copy lambda and persists all changed fields to [Prefs]. */
    fun update(transform: Settings.() -> Settings) {
        val prev = value
        val next = prev.transform()
        if (next == prev) return
        if (next.themeMode != prev.themeMode) p.setInt("themeMode", next.themeMode.ordinal)
        if (next.amoled != prev.amoled) p.setBool("amoled", next.amoled)
        if (next.useDynamicColor != prev.useDynamicColor) p.setBool("useDynamicColor", next.useDynamicColor)
        if (next.dataSaver != prev.dataSaver) p.setBool("x_dataSaver", next.dataSaver)
        if (next.blurSensitive != prev.blurSensitive) p.setBool("x_blurSensitive", next.blurSensitive)
        if (next.swipeActions != prev.swipeActions) p.setBool("swipeActions", next.swipeActions)
        if (next.defaultHomeFollowing != prev.defaultHomeFollowing) p.setBool("x_defaultHomeFollowing", next.defaultHomeFollowing)
        if (next.autoplayMedia != prev.autoplayMedia) p.setBool("autoplayMedia", next.autoplayMedia)
        if (next.feedGalleryCarousel != prev.feedGalleryCarousel) p.setBool("feedGalleryCarousel", next.feedGalleryCarousel)
        if (next.loopVideos != prev.loopVideos) p.setBool("loopVideos", next.loopVideos)
        if (next.newPostsPill != prev.newPostsPill) p.setBool("newPostsPill", next.newPostsPill)
        if (next.backScrollsToTop != prev.backScrollsToTop) p.setBool("backScrollsToTop", next.backScrollsToTop)
        if (next.textScale != prev.textScale) p.setDouble("textScale", next.textScale)
        if (next.postTextScale != prev.postTextScale) p.setDouble("postTextScale", next.postTextScale)
        if (next.appFont != prev.appFont) p.setString("appFont", next.appFont.key)
        if (next.notifyInbox != prev.notifyInbox) p.setBool("notifyInbox", next.notifyInbox)
        if (next.inboxCheckMinutes != prev.inboxCheckMinutes) p.setInt("inboxCheckMinutes", next.inboxCheckMinutes)
        if (next.appLock != prev.appLock) p.setBool("appLock", next.appLock)
        if (next.pinnedListIds != prev.pinnedListIds) p.setStringList("x_pinnedListIds", next.pinnedListIds)
        if (next.pinnedListNames != prev.pinnedListNames) p.setString("x_pinnedListNames", encodeStringMap(next.pinnedListNames))
        if (next.pinnedCommunityIds != prev.pinnedCommunityIds) p.setStringList("x_pinnedCommunityIds", next.pinnedCommunityIds)
        if (next.pinnedCommunityNames != prev.pinnedCommunityNames) p.setString("x_pinnedCommunityNames", encodeStringMap(next.pinnedCommunityNames))
        if (next.showViewCounts != prev.showViewCounts) p.setBool("x_showViewCounts", next.showViewCounts)
        if (next.hidePromoted != prev.hidePromoted) p.setBool("x_hidePromoted", next.hidePromoted)
        if (next.preferXNativeTranslate != prev.preferXNativeTranslate) p.setBool("x_preferXNativeTranslate", next.preferXNativeTranslate)
        if (next.offlineCache != prev.offlineCache) p.setBool("x_offlineCache", next.offlineCache)
        if (next.postDisplay != prev.postDisplay) p.setString("x_postDisplayName", next.postDisplay.name)
        if (next.cornerRoundness != prev.cornerRoundness) p.setInt("cornerRoundness", next.cornerRoundness.ordinal)
        if (next.headerHeight != prev.headerHeight) p.setInt("headerHeight", next.headerHeight.ordinal)
        if (next.navStyle != prev.navStyle) p.setInt("navStyle", next.navStyle)
        if (next.navLabels != prev.navLabels) p.setBool("navLabels", next.navLabels)
        if (next.navOutline != prev.navOutline) p.setBool("navOutline", next.navOutline)
        if (next.dimRead != prev.dimRead) p.setBool("x_dimRead", next.dimRead)
        if (next.dimReadTextOnly != prev.dimReadTextOnly) p.setBool("dimReadTextOnly", next.dimReadTextOnly)
        if (next.swipePostStart != prev.swipePostStart) p.setString("x_swipePostStart", next.swipePostStart.key)
        if (next.swipePostEnd != prev.swipePostEnd) p.setString("x_swipePostEnd", next.swipePostEnd.key)
        if (next.homeFab != prev.homeFab) p.setInt("x_homeFab", next.homeFab.ordinal)
        if (next.fabHideOnScroll != prev.fabHideOnScroll) p.setBool("fabHideOnScroll", next.fabHideOnScroll)
        if (next.aiBaseUrl != prev.aiBaseUrl) p.setString("aiBaseUrl", next.aiBaseUrl)
        if (next.aiModel != prev.aiModel) p.setString("aiModel", next.aiModel)
        if (next.aiSummaryLanguage != prev.aiSummaryLanguage) p.setString("aiSummaryLanguage", next.aiSummaryLanguage)
        _state.value = next
    }
}
