package ru.nyxsed.thetome.server

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val LOCAL_LINK = Regex("""(?:src|href)="(/[^"#]+)"""")
private val CSS_URL = Regex("""url\("(/[^"]+)"\)""")
private val JS_IMPORT = Regex("""from "\./([^"]+)"""")

class WebClientTest {

    @Test
    fun `join link and the start page give the same app`() = withServer {
        val start = client.get("/")
        val join = client.get("/r/K7MPQ")

        listOf(start, join).forEach {
            assertEquals(HttpStatusCode.OK, it.status)
            assertEquals("text/html", it.contentType()?.withoutParameters().toString())
            assertEquals("no-cache", it.headers[HttpHeaders.CacheControl])
        }
        assertEquals(start.bodyAsText(), join.bodyAsText())
    }

    @Test
    fun `everything the page refers to is served with a fitting type`() = withServer {
        val html = client.get("/r/K7MPQ").bodyAsText()
        val files = LOCAL_LINK.findAll(html).map { it.groupValues[1] }.toMutableSet()
        files += CSS_URL.findAll(client.get("/css/app.css").bodyAsText()).map { it.groupValues[1] }
        val modules = listOf("app", "role-view", "script-view").map { client.get("/js/$it.js").bodyAsText() }
        val scripts = JS_IMPORT.findAll(modules.joinToString("\n"))
        files += scripts.map { "/js/${it.groupValues[1]}" }

        assertTrue(files.size >= 8, "expected more files than $files")
        files.forEach { file ->
            val response = client.get(file)
            assertEquals(HttpStatusCode.OK, response.status, file)
            val expected = when (file.substringAfterLast('.')) {
                "js" -> "javascript"
                "css" -> "text/css"
                else -> "image/webp"
            }
            assertTrue(expected in response.contentType().toString(), "$file is ${response.contentType()}")
        }
    }

    @Test
    fun `images may be cached, code may not`() = withServer {
        val image = client.get("/assets/icon_washerwoman.webp")
        val script = client.get("/js/app.js")

        assertEquals("max-age=86400", image.headers[HttpHeaders.CacheControl])
        assertEquals("no-cache", script.headers[HttpHeaders.CacheControl])
    }

    @Test
    fun `page may load things only from this server and can't be framed`() = withServer {
        val policy = client.get("/r/K7MPQ").headers["Content-Security-Policy"].orEmpty()

        assertTrue("default-src 'self'" in policy, policy)
        assertTrue("frame-ancestors 'none'" in policy, policy)
    }

    @Test
    fun `resources outside the static folder stay private`() = withServer {
        listOf("/logback.xml", "/assets/..%2F..%2Flogback.xml", "/%2e%2e/logback.xml").forEach {
            assertTrue(client.get(it).status != HttpStatusCode.OK, it)
        }
    }
}
