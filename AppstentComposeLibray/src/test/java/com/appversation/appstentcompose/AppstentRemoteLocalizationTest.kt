package com.appversation.appstentcompose

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.URL

class AppstentRemoteLocalizationTest {
    @get:Rule val directory = TemporaryFolder()

    private val scope = CatalogRequestScope("https://example.test/content/", "qa", "one")

    @Test
    fun onlyActiveCatalogsAreFetchedAndCachedByRevisionAndScope() = runBlocking {
        val server = CatalogServer()
        val loader = RemoteStringCatalogs(directory.root, server::respond)
        val document = JSONObject().put("type", "text").put("text", "{{headline}}")
        fun title(localization: AppstentLocalization) = localization.resolveView(document).getString(keyName = "text")

        val french = loader.load(scope, listOf("fr-CA"))
        assertEquals("Commander", title(french))
        assertEquals("Order help", french.lookup("{{detail}}").value)
        assertEquals(listOf("manifest", "fr", "en"), server.requests)

        server.french = "d"
        assertEquals("Checkout", title(loader.load(scope, listOf("en"))))
        assertEquals("Valider", title(loader.load(scope, listOf("fr"))))
        assertEquals(listOf("manifest", "manifest", "fr"), server.requests.drop(3))

        server.status = 0
        val reopened = RemoteStringCatalogs(directory.root, server::respond)
        assertEquals("Valider", title(reopened.load(scope, listOf("fr-CA"))))
        for (other in listOf(scope.copy(apiKey = "two"), scope.copy(environment = "prod"),
            scope.copy(baseUrl = "https://other.test/content/"))) {
            assertEquals("", title(reopened.load(other, listOf("fr"))))
        }
        server.status = 403
        assertEquals("", title(loader.load(scope, listOf("fr"))))
        server.status = 0
        assertEquals("", title(reopened.load(scope, listOf("fr"))))
    }

    @Test
    fun changedCatalogRevisionTriggersAFreshManifest() = runBlocking {
        val server = CatalogServer().apply { race = true }
        val loader = RemoteStringCatalogs(directory.root, server::respond)
        val result = loader.load(scope, listOf("fr"))
        assertEquals("Valider", result.lookup("{{headline}}").value)
        assertEquals(listOf("manifest", "fr", "en", "manifest", "fr"), server.requests)
    }

    private class CatalogServer {
        val requests = mutableListOf<String>()
        var french = "b"
        var status = 200
        var race = false

        fun respond(url: URL, headers: Map<String, String>): RequestHandler.HttpResponse {
            check(headers.getValue("x-api-key").isNotEmpty())
            val locale = url.query?.substringAfter("locale=")
            requests.add(locale ?: "manifest")
            if (status == 0) throw IOException("Offline")
            if (status != 200) return RequestHandler.HttpResponse(status, "", url)
            val body = JSONObject().put("contentEnvironment", "qa")
            if (locale == null) {
                body.put("sourceLocale", "en").put("revisions", JSONObject(mapOf(
                    "en" to "a".repeat(64), "fr" to french.repeat(64), "ja" to "c".repeat(64),
                )))
            } else {
                if (locale == "fr" && race) {
                    french = "d"
                    race = false
                }
                val copy = if (locale == "fr") {
                    mapOf("headline" to if (french == "b") "Commander" else "Valider")
                } else {
                    mapOf("headline" to "Checkout", "detail" to "Order help")
                }
                body.put("locale", locale).put("revision", (if (locale == "fr") french else "a").repeat(64))
                    .put("catalog", JSONObject().put("catalogVersion", 1).put("locale", locale)
                        .put("strings", JSONObject(copy)))
            }
            return RequestHandler.HttpResponse(status, body.toString(), url)
        }
    }
}
