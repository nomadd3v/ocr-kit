package dev.nomadd3v.ocrkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for [RequestParser], the `POST /ocr` body validation. */
class RequestParserTest {

    private fun bad(raw: String?): String =
        (RequestParser.parse(raw) as RequestParser.Result.Bad).message

    @Test fun parsesImagesInOrder() {
        val result = RequestParser.parse("""{"images":["QUJD","REVG"]}""")
        assertEquals(RequestParser.Result.Ok(listOf("QUJD", "REVG")), result)
    }

    @Test fun stripsDataUriPrefix() {
        val result = RequestParser.parse("""{"images":["data:image/png;base64,QUJD"]}""")
        assertEquals(RequestParser.Result.Ok(listOf("QUJD")), result)
    }

    @Test fun leavesPlainBase64Alone() = assertEquals("QUJD", RequestParser.stripDataUri("QUJD"))

    @Test fun dataPrefixWithoutCommaIsKept() =
        assertEquals("data:broken", RequestParser.stripDataUri("data:broken"))

    @Test fun nullAndBlankBodiesAreRejected() {
        assertEquals("Empty body.", bad(null))
        assertEquals("Empty body.", bad("   "))
    }

    @Test fun invalidJsonGivesFixedMessageNotParserDetails() {
        val message = bad("{not json")
        assertEquals("Body is not valid JSON.", message)
    }

    @Test fun missingOrEmptyImagesAreRejected() {
        assertEquals("No images provided.", bad("{}"))
        assertEquals("No images provided.", bad("""{"images":[]}"""))
        assertEquals("No images provided.", bad("""{"images":"QUJD"}"""))
    }

    @Test fun nonStringEntryIsRejectedWithItsIndex() {
        assertEquals("images[1] must be a base64 string.", bad("""{"images":["QUJD",5]}"""))
        assertEquals("images[0] must be a base64 string.", bad("""{"images":[null]}"""))
    }

    @Test fun limitIsEnforced() {
        fun body(n: Int) = """{"images":[${List(n) { "\"QQ==\"" }.joinToString(",")}]}"""
        assertTrue(RequestParser.parse(body(RequestParser.MAX_IMAGES)) is RequestParser.Result.Ok)
        assertEquals(
            "Too many images (max ${RequestParser.MAX_IMAGES}).",
            bad(body(RequestParser.MAX_IMAGES + 1)),
        )
    }
}
