package com.bennybar.luli_for_reddit.data

import com.bennybar.luli_for_reddit.model.Poll
import com.bennybar.luli_for_reddit.model.PollChoice
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Parser for X poll cards across GraphQL `binding_values` (array or object),
 * CAPI (`caps.x.com/v2/capi/passthrough/1`) vote responses, and in-place vote merging.
 */
object XPollParser {

    fun parse(rawJson: String, fallbackCreatedAtMs: Long = 0L): Poll? {
        if (rawJson.isBlank()) return null
        val json = runCatching { JSONObject(rawJson.trim()) }.getOrNull() ?: return null
        return parse(json, fallbackCreatedAtMs)
    }

    fun parse(json: JSONObject?, fallbackCreatedAtMs: Long = 0L): Poll? {
        if (json == null) return null
        val cardCandidate = json.optJSONObject("card") ?: json
        return parseCardJson(cardCandidate, fallbackCreatedAtMs)
    }

    fun parseCardJson(cardObj: JSONObject?, fallbackCreatedAtMs: Long = 0L): Poll? {
        if (cardObj == null) return null
        val legacy = cardObj.optJSONObject("legacy") ?: cardObj
        val cardName = legacy.optString("name")
            .ifBlank { cardObj.optString("name") }
            .ifBlank { cardObj.optString("card_name") }
        val bindingValuesNode = legacy.opt("binding_values") ?: cardObj.opt("binding_values")

        val values = extractBindingValues(bindingValuesNode)
        if (values.isEmpty()) return null

        val looksLikePoll = cardName.startsWith("poll", ignoreCase = true) || values.containsKey("choice1_label")
        if (!looksLikePoll) return null

        val choices = (1..4).mapNotNull { idx ->
            val label = values["choice${idx}_label"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val votes = values["choice${idx}_count"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            PollChoice(index = idx, label = label, votes = votes)
        }
        if (choices.isEmpty()) return null

        val totalVotes = choices.sumOf { it.votes }
        val selectedChoice = values["selected_choice"]?.toIntOrNull()?.takeIf { idx ->
            choices.any { it.index == idx }
        }
        val endsAtMs = resolveEndTimeEpochMs(
            rawEnd = values["end_datetime_utc"],
            rawLastUpdated = values["last_updated_datetime_utc"],
            durationMinutes = values["duration_minutes"]?.toLongOrNull(),
            fallbackCreatedAtMs = fallbackCreatedAtMs,
        )
        val countsAreFinal = values["counts_are_final"].equals("true", ignoreCase = true)
        val cardUri = cardObj.optString("rest_id")
            .ifBlank { legacy.optString("url") }
            .ifBlank { cardObj.optString("url") }
            .ifBlank { values["card_uri"].orEmpty() }

        return Poll(
            cardUri = cardUri,
            choices = choices,
            totalVotes = totalVotes,
            endsAtEpochMs = endsAtMs,
            isFinal = countsAreFinal,
            votedChoiceIndex = selectedChoice,
            cardName = cardName,
        )
    }

    fun mergeVoteResponse(previous: Poll, responseBody: String, votedChoiceIndex: Int): Poll {
        val parsed = parse(responseBody) ?: return previous.withLocalVote(votedChoiceIndex)
        val parsedByIndex = parsed.choices.associateBy { it.index }
        val mergedChoices = previous.choices.map { prevChoice ->
            val remote = parsedByIndex[prevChoice.index]
            if (remote != null) {
                val floorVotes = if (prevChoice.index == votedChoiceIndex) {
                    maxOf(remote.votes, prevChoice.votes + 1L)
                } else {
                    maxOf(remote.votes, prevChoice.votes)
                }
                prevChoice.copy(label = remote.label.ifBlank { prevChoice.label }, votes = floorVotes)
            } else if (prevChoice.index == votedChoiceIndex) {
                prevChoice.copy(votes = prevChoice.votes + 1L)
            } else {
                prevChoice
            }
        }
        return previous.copy(
            cardUri = parsed.cardUri.ifBlank { previous.cardUri },
            cardName = parsed.cardName.ifBlank { previous.cardName },
            choices = mergedChoices,
            totalVotes = maxOf(parsed.totalVotes, mergedChoices.sumOf { it.votes }),
            endsAtEpochMs = if (parsed.endsAtEpochMs > 0L) parsed.endsAtEpochMs else previous.endsAtEpochMs,
            isFinal = parsed.isFinal || previous.isFinal,
            votedChoiceIndex = parsed.votedChoiceIndex ?: votedChoiceIndex,
        )
    }

    private fun extractBindingValues(node: Any?): Map<String, String> {
        val map = mutableMapOf<String, String>()
        when (node) {
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val entry = node.optJSONObject(i) ?: continue
                    val key = entry.optString("key")
                    val vObj = entry.optJSONObject("value") ?: continue
                    val v = extractTypedValue(vObj)
                    if (key.isNotBlank() && v.isNotBlank()) map[key] = v
                }
            }
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val vObj = node.optJSONObject(key)
                    val v = if (vObj != null) extractTypedValue(vObj) else node.optString(key)
                    if (key.isNotBlank() && v.isNotBlank()) map[key] = v
                }
            }
        }
        return map
    }

    private fun extractTypedValue(vObj: JSONObject): String {
        val s = vObj.optString("string_value")
        if (s.isNotBlank()) return s
        if (vObj.has("boolean_value") && !vObj.isNull("boolean_value")) return vObj.optBoolean("boolean_value").toString()
        if (vObj.has("integer_value") && !vObj.isNull("integer_value")) return vObj.optLong("integer_value").toString()
        return ""
    }

    private fun resolveEndTimeEpochMs(
        rawEnd: String?,
        rawLastUpdated: String?,
        durationMinutes: Long?,
        fallbackCreatedAtMs: Long,
    ): Long {
        val parsedEnd = parseFlexibleTimestamp(rawEnd.orEmpty())
        if (parsedEnd > 0L) return parsedEnd
        if (durationMinutes != null && durationMinutes > 0L) {
            val baseMs = fallbackCreatedAtMs.takeIf { it > 0L } ?: parseFlexibleTimestamp(rawLastUpdated.orEmpty())
            if (baseMs > 0L) return baseMs + durationMinutes * 60_000L
        }
        return 0L
    }

    private fun parseFlexibleTimestamp(raw: String): Long {
        if (raw.isBlank()) return 0L
        raw.toLongOrNull()?.let { n -> return if (n > 10_000_000_000L) n else n * 1000L }
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "EEE MMM dd HH:mm:ss Z yyyy",
        )
        for (p in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(p, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(raw)?.time
            }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return 0L
    }
}
