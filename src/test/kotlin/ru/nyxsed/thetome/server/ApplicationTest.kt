package ru.nyxsed.thetome.server

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import ru.nyxsed.thetome.server.config.AppConfig
import kotlin.test.Test
import kotlin.test.assertEquals

class ApplicationTest {

    private fun withServer(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application { module(AppConfig.fromEnv(emptyMap())) }
        block()
    }

    @Test
    fun `health returns ok`() = withServer {
        val response = client.get("/health")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(ContentType.Application.Json, response.contentType()?.withoutParameters())
        assertEquals("""{"status":"ok"}""", response.bodyAsText())
    }

    @Test
    fun `robots forbids indexing`() = withServer {
        val response = client.get("/robots.txt")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(listOf("User-agent: *", "Disallow: /"), response.bodyAsText().trim().lines())
        assertEquals("noindex, nofollow", response.headers["X-Robots-Tag"])
    }

    @Test
    fun `unknown path returns 404`() = withServer {
        assertEquals(HttpStatusCode.NotFound, client.get("/nope").status)
    }
}
