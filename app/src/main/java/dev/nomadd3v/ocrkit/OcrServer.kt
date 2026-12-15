package dev.nomadd3v.ocrkit

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * HTTP front for ML Kit text recognition.
 *
 * Speaks the EXACT contract the reference box/phone services already expose
 * (a private predecessor) — external callers (an MCP client,
 * `lib/ocrMenu.ts`-style consumers) read `text` / `mean_confidence` /
 * `results[]` off it by name, snake_case, not camel. A field renamed here
 * does not raise an error over there, it silently reads undefined and looks
 * like "OCR found nothing".
 *
 * Every route requires `X-Api-Key` — see AuthGate. Unlike the reference,
 * there is no unauthenticated endpoint at all, including /health, so a
 * network scan reveals nothing.
 *
 * Bytes only: this never fetches a URL, same rule as the reference service.
 */
class OcrServer(private val context: Context, port: Int) : NanoHTTPD("0.0.0.0", port) {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    override fun serve(session: IHTTPSession): Response {
        return try {
            val apiKey = session.headers["x-api-key"]
            if (!AuthGate.isAuthorized(context, apiKey)) {
                return unauthorized()
            }
            when {
                session.uri == "/health" -> json(JSONObject().put("ok", true).put("engine", "mlkit"))
                session.uri == "/ocr" && session.method == Method.POST -> handleOcr(session)
                else -> newFixedLengthResponse(
                    Response.Status.NOT_FOUND, "application/json", """{"error":"not found"}"""
                )
            }
        } catch (t: Throwable) {
            // Details go to the device log only, never to the caller.
            Log.e(TAG, "serve failed", t)
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR, "application/json", """{"error":"internal error"}"""
            )
        }
    }

    private fun handleOcr(session: IHTTPSession): Response {
        val body = HashMap<String, String>()
        session.parseBody(body)
        val images = when (val parsed = RequestParser.parse(body["postData"])) {
            is RequestParser.Result.Bad -> return bad(parsed.message)
            is RequestParser.Result.Ok -> parsed.images
        }

        val results = JSONArray()
        val allConfs = ArrayList<Double>()
        val allText = StringBuilder()
        for ((i, payload) in images.withIndex()) {
            val outcome = recognizeImage(i, payload)
            results.put(outcome.entry)
            allConfs.addAll(outcome.confs)
            if (outcome.text.isNotEmpty()) {
                if (allText.isNotEmpty()) allText.append("\n\n")
                allText.append(outcome.text)
            }
        }

        return json(
            JSONObject()
                .put("results", results)
                .put("text", allText.toString())
                .put("mean_confidence", allConfs.orZero())
        )
    }

    /** One image's result entry plus the pieces the batch totals need. */
    private class ImageOutcome(val entry: JSONObject, val text: String, val confs: List<Double>)

    /**
     * Decode and recognise one base64 image. A failure here must not fail the
     * batch: it becomes an entry with empty text and a fixed error string
     * (never the exception message, which can expose internals).
     */
    private fun recognizeImage(index: Int, payload: String): ImageOutcome {
        val started = System.currentTimeMillis()
        val entry = JSONObject().put("index", index)
        return try {
            val bytes = try {
                Base64.decode(payload, Base64.DEFAULT)
            } catch (_: IllegalArgumentException) {
                throw UserError("Not valid base64.")
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw UserError("Not a decodable image.")

            val text = recognizeBlocking(InputImage.fromBitmap(bitmap, 0))
            val lines = JSONArray()
            val confs = ArrayList<Double>()
            for (block in text.textBlocks) {
                for (line in block.lines) {
                    // ML Kit's per-line confidence is nullable; treat an
                    // absent value as 1.0 rather than 0.0 so a null does
                    // not drag mean_confidence to zero and look like a bad
                    // read. It is a log-only field on the caller's side.
                    val conf = (line.confidence ?: 1.0f).toDouble()
                    lines.put(JSONObject().put("text", line.text).put("conf", conf))
                    confs.add(conf)
                }
            }
            val joined = text.textBlocks.flatMap { it.lines }.joinToString("\n") { it.text }
            entry.put("lines", lines)
            entry.put("text", joined)
            entry.put("mean_confidence", confs.orZero())
            entry.put("ms", System.currentTimeMillis() - started)
            ImageOutcome(entry, joined, confs)
        } catch (t: Throwable) {
            Log.w(TAG, "image $index failed", t)
            entry.put("lines", JSONArray())
            entry.put("text", "")
            entry.put("mean_confidence", 0.0)
            entry.put("ms", System.currentTimeMillis() - started)
            entry.put("error", if (t is UserError) t.message else "Recognition failed.")
            ImageOutcome(entry, "", emptyList())
        }
    }

    /** A failure whose message is safe to show the caller. */
    private class UserError(message: String) : Exception(message)

    /** ML Kit is callback-based; the HTTP thread waits. */
    private fun recognizeBlocking(image: InputImage): com.google.mlkit.vision.text.Text {
        var out: com.google.mlkit.vision.text.Text? = null
        var err: Throwable? = null
        val latch = CountDownLatch(1)
        recognizer.process(image)
            .addOnSuccessListener { out = it; latch.countDown() }
            .addOnFailureListener { err = it; latch.countDown() }
        if (!latch.await(60, TimeUnit.SECONDS)) throw IllegalStateException("OCR timed out.")
        err?.let { throw it }
        return out ?: throw IllegalStateException("OCR returned nothing.")
    }

    private fun json(obj: JSONObject) =
        newFixedLengthResponse(Response.Status.OK, "application/json", obj.toString())

    private fun bad(msg: String) = newFixedLengthResponse(
        Response.Status.BAD_REQUEST, "application/json", JSONObject().put("error", msg).toString()
    )

    // Same shape for missing vs. wrong key — distinguishing the two itself
    // leaks information to an unauthenticated caller.
    private fun unauthorized() = newFixedLengthResponse(
        Response.Status.UNAUTHORIZED, "application/json", """{"error":"unauthorized"}"""
    )

    companion object {
        const val TAG = "OcrKit"
    }
}

private fun List<Double>.orZero(): Double = if (isEmpty()) 0.0 else average()
