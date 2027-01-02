package com.bennybar.luli_for_reddit.nav

import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.XArticle
import com.bennybar.luli_for_reddit.model.XUser
import java.util.Collections

/** In-memory handoff cache so opening a tweet, profile, or article paints immediately while full data loads. */
object NavCache {
    private val tweets = Collections.synchronizedMap(
        object : LinkedHashMap<String, Tweet>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Tweet>?) = size > 120
        },
    )
    private val users = Collections.synchronizedMap(
        object : LinkedHashMap<String, XUser>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, XUser>?) = size > 120
        },
    )
    private val articles = Collections.synchronizedMap(
        object : LinkedHashMap<String, XArticle>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, XArticle>?) = size > 24
        },
    )

    fun putTweet(tweet: Tweet) {
        tweets[tweet.id] = tweet
        putUser(tweet.author)
        tweet.quotedTweet?.toTweet()?.let { qt ->
            if (!tweets.containsKey(qt.id)) tweets[qt.id] = qt
            putUser(qt.author)
        }
    }

    fun getTweet(id: String): Tweet? = tweets[id]

    fun putUser(user: XUser) {
        val key = user.handle.trim().removePrefix("@").lowercase()
        if (key.isNotEmpty()) users[key] = user
    }

    fun getUser(handle: String): XUser? {
        val key = handle.trim().removePrefix("@").lowercase()
        return if (key.isEmpty()) null else users[key]
    }

    fun putArticle(tweetId: String, article: XArticle) {
        articles[tweetId] = article
    }

    fun getArticle(tweetId: String): XArticle? = articles[tweetId]

    fun clear() {
        tweets.clear()
        users.clear()
        articles.clear()
    }
}
