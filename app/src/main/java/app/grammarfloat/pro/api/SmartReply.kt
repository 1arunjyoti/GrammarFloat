package app.grammarfloat.pro.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class SmartReplyResponse(val replies: List<String>)

fun parseSmartReplies(raw: String): List<String> {
    val json = raw.trim()
        .removePrefix("```json")
        .removePrefix("```")
        .removeSuffix("```")
        .trim()
    val replies = try {
        NetworkModule.json.parseToJsonElement(json).jsonObject["replies"]
            ?.jsonArray?.map { it.jsonPrimitive.content.trim() }
    } catch (_: Exception) {
        null
    }
    if (replies == null || replies.size != 3 || replies.any { it.isBlank() }) {
        throw ApiException.ParseError("Smart Reply returned an invalid response")
    }
    return replies
}
