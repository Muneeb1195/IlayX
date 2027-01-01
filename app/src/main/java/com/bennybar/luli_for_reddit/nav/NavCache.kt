package com.bennybar.luli_for_reddit.nav

import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.XArticle
import java.util.Collections

/** In-memory handoff cache so opening a tweet or article paints immediately while full data loads. */
object NavCache {
    private val tweets = Collections.synchronizedMap(
        object : LinkedHashMap<String, Tweet>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Tweet>?) = size > 120
        },
    )
    private val articles = Collections.synchronizedMap(
        object : LinkedHashMap<String, XArticle>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, XArticle>?) = size > 24
        },
    )

    fun putTweet(tweet: Tweet) {
        tweets[tweet.id] = tweet
    }

    fun getTweet(id: String): Tweet? = tweets[id]

    fun putArticle(tweetId: String, article: XArticle) {
        articles[tweetId] = article
    }

    fun getArticle(tweetId: String): XArticle? = articles[tweetId]

    fun clear() {
        tweets.clear()
        articles.clear()
    }
}
