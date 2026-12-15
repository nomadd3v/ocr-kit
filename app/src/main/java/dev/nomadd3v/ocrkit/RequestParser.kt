package dev.nomadd3v.ocrkit

import org.json.JSONException
import org.json.JSONObject

/**
 * Parsing and validation of the `POST /ocr` body, kept free of Android
 * classes so it runs in plain JVM unit tests.
 */
object RequestParser {

    /** Most images accepted in one request. */
    const val MAX_IMAGES = 12

    /** Outcome of [parse]: either the base64 image payloads or a client-safe error message. */
    sealed class Result {
        data class Ok(val images: List<String>) : Result()
        data class Bad(val message: String) : Result()
    }

    /**
     * Parse `{"images": ["<base64>", ...]}`. Each entry may carry a data-URI
     * prefix (`data:image/png;base64,`), which is stripped. Never throws:
     * malformed input comes back as [Result.Bad] with a fixed message, so
     * parser internals are not echoed to the caller.
     */
    fun parse(raw: String?): Result {
        if (raw.isNullOrBlank()) return Result.Bad("Empty body.")
        val root = try {
            JSONObject(raw)
        } catch (_: JSONException) {
            return Result.Bad("Body is not valid JSON.")
        }
        val array = root.optJSONArray("images") ?: return Result.Bad("No images provided.")
        if (array.length() == 0) return Result.Bad("No images provided.")
        if (array.length() > MAX_IMAGES) return Result.Bad("Too many images (max $MAX_IMAGES).")

        val images = ArrayList<String>(array.length())
        for (i in 0 until array.length()) {
            val item = array.opt(i)
            if (item !is String) return Result.Bad("images[$i] must be a base64 string.")
            images.add(stripDataUri(item))
        }
        return Result.Ok(images)
    }

    /** Drop a leading `data:...;base64,` prefix if present; otherwise return [value] unchanged. */
    fun stripDataUri(value: String): String =
        if (value.startsWith("data:")) value.substringAfter(",", value) else value
}
