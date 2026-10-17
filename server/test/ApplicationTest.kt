package io.github.ptitjes.lava.server

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlin.test.assertEquals

val ApplicationTest by testSuite {

    testSuite("Root routing") {
        test("returns OK with greeting on GET /.") {
            testApplication {
                application {
                    module()
                }
                val response = client.get("/")
                assertEquals(HttpStatusCode.OK, response.status)
                assertEquals("Hello, Ktor!", response.bodyAsText())
            }
        }
    }
}
