package com.appversation.appstentcompose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import javax.net.ssl.SSLException

/** Resolve CMS strings for a Compose document and its loaded descendants. */
@Composable
fun rememberAppstentRemoteLocalization(
    preferredLocales: List<String>,
    refreshVersion: Int = 0,
): AppstentLocalization {
    val directory = File(LocalContext.current.applicationContext.cacheDir, "appstent-localization-v1")
    val repository = remember { ViewContentRepository() }
    val scope = repository.localizationScope()
    val selection = preferredLocales.toList()
    var localization by remember(scope, selection) {
        mutableStateOf(AppstentLocalization("", selection, emptyMap()))
    }
    LaunchedEffect(scope, selection, refreshVersion) {
        try {
            localization = RemoteStringCatalogs(directory).load(scope, selection)
        } catch (_: JSONException) {
            // A malformed localization response should not prevent document rendering.
        } catch (_: SSLException) {
            // TLS failures do not authorize use of an older manifest.
        }
    }
    return localization
}

internal data class CatalogRequestScope(
    val baseUrl: String,
    val environment: String,
    val apiKey: String,
) {
    val cacheKey: String
        get() = MessageDigest.getInstance("SHA-256")
            .digest(listOf(baseUrl, environment, apiKey).joinToString("\u0000").toByteArray())
            .joinToString("") { "%02x".format(it) }
}

internal class RemoteStringCatalogs(
    private val directory: File,
    private val transport: (URL, Map<String, String>) -> RequestHandler.HttpResponse = { url, headers ->
        RequestHandler.requestGETResponse(url, headers, timeoutMillis = 15_000)
    },
) {
    private data class Manifest(val data: JSONObject?, val offline: Boolean)
    private data class CatalogFile(val strings: Map<String, String>? = null, val status: Int = 0)

    suspend fun load(scope: CatalogRequestScope, preferences: List<String>): AppstentLocalization =
        withContext(Dispatchers.IO) {
            val preferred = preferences.toList()
            fun result(source: String = "", files: Map<String, Map<String, String>> = emptyMap()) =
                AppstentLocalization(source, preferred, files)

            if (scope.apiKey.isEmpty()) return@withContext result()
            val scopeKey = scope.cacheKey
            repeat(2) { attempt ->
                val (manifest, offline) = manifest(scope, scopeKey)
                val source = manifest?.opt("sourceLocale") as? String ?: return@withContext result()
                val revisions = manifest.getJSONObject("revisions")
                val files = linkedMapOf<String, Map<String, String>>()
                var changed = false
                for (locale in result(source).candidates) {
                    val revision = revisions.opt(locale) as? String ?: continue
                    if (!revisionPattern.matches(revision)) continue
                    val file = catalog(scope, scopeKey, locale, revision, offline)
                    if (file.status == 401 || file.status == 403) {
                        save("$scopeKey-manifest", "null")
                        return@withContext result()
                    }
                    if (file.status == 404 || file.status == 409) changed = true
                    file.strings?.let { files[locale] = it }
                }
                if (!changed || attempt == 1) return@withContext result(source, files)
            }
            result()
        }

    private suspend fun manifest(scope: CatalogRequestScope, scopeKey: String): Manifest {
        val entry = "$scopeKey-manifest"
        val response = fetch(scope, entry)
        if (response == null || response.statusCode == 429 || response.statusCode >= 500) {
            return Manifest(cached(entry)?.takeIf { validManifest(it, scope) }, true)
        }
        if (response.statusCode !in 200..299) {
            save(entry, "null")
            return Manifest(null, false)
        }
        val manifest = JSONObject(response.body)
        if (!validManifest(manifest, scope)) throw JSONException("Invalid Appstent localization manifest")
        save(entry, response.body)
        return Manifest(manifest, false)
    }

    private suspend fun catalog(
        scope: CatalogRequestScope, scopeKey: String, locale: String, revision: String, offline: Boolean,
    ): CatalogFile {
        val entry = "$scopeKey-$revision"
        strings(cached(entry), locale)?.let { return CatalogFile(it) }
        if (offline) return CatalogFile()
        val response = fetch(scope, entry, locale) ?: return CatalogFile()
        if (response.statusCode !in 200..299) return CatalogFile(status = response.statusCode)
        val data = JSONObject(response.body)
        if (data.opt("contentEnvironment") != scope.environment || data.opt("locale") != locale) {
            throw JSONException("Invalid Appstent catalog response")
        }
        if (data.opt("revision") != revision) return CatalogFile(status = 409)
        val catalog = data.optJSONObject("catalog") ?: throw JSONException("Missing Appstent string catalog")
        val values = strings(catalog, locale) ?: throw JSONException("Invalid Appstent string catalog")
        save(entry, catalog.toString())
        return CatalogFile(values)
    }

    private fun validManifest(json: JSONObject, scope: CatalogRequestScope): Boolean =
        json.opt("contentEnvironment") == scope.environment &&
            (json.isNull("sourceLocale") || json.opt("sourceLocale") is String) &&
            json.optJSONObject("revisions") != null

    private fun strings(json: JSONObject?, locale: String): Map<String, String>? {
        if (json == null || json.opt("catalogVersion") != 1 || json.opt("locale") != locale) return null
        val values = json.optJSONObject("strings") ?: return null
        return values.keys().asSequence().associateWith { values.opt(it) as? String ?: return null }
    }

    private fun cached(key: String): JSONObject? = try {
        JSONObject(File(directory, key).readText())
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }

    private fun save(key: String, value: String) {
        try {
            directory.mkdirs()
            val temporary = File.createTempFile("catalog-", ".tmp", directory)
            try {
                temporary.writeText(value)
                temporary.renameTo(File(directory, key))
            } finally {
                temporary.delete()
            }
        } catch (_: IOException) {
            // The cache is optional for online rendering.
        }
    }

    private suspend fun fetch(scope: CatalogRequestScope, key: String, locale: String? = null): RequestHandler.HttpResponse? {
        val task = synchronized(pending) {
            pending[key] ?: requests.async(start = CoroutineStart.LAZY) {
                val query = locale?.let { "?locale=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
                try {
                    transport(
                        URL(scope.baseUrl + "__appstent/localization" + query),
                        RequestHandler.appstentHeaders(scope.environment, mapOf("x-api-key" to scope.apiKey)),
                    )
                } catch (error: SSLException) {
                    throw error
                } catch (_: IOException) {
                    null
                }
            }.also { request ->
                pending[key] = request
                request.invokeOnCompletion { synchronized(pending) { pending.remove(key) } }
            }
        }
        return task.await()
    }

    private companion object {
        val revisionPattern = Regex("[a-f0-9]{64}")
        val requests = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pending = mutableMapOf<String, Deferred<RequestHandler.HttpResponse?>>()
    }
}
