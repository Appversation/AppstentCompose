package com.appversation.appstentcompose

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import org.json.JSONArray
import org.json.JSONObject

internal val LocalAppstentLocalization = staticCompositionLocalOf<AppstentLocalization?> { null }

/** Bundled catalogs for the current Appstent content environment. */
@Stable
class AppstentLocalization(
    private val sourceLocale: String,
    preferredLocales: List<String>,
    catalogs: Map<String, Map<String, String>>,
    private val onMissingKey: ((String) -> Unit)? = null,
) {
    private val catalogs = catalogs.mapValues { it.value.toMap() }
    var candidates by mutableStateOf(candidateLocales(preferredLocales))
        private set

    fun updatePreferredLocales(preferredLocales: List<String>) {
        candidates = candidateLocales(preferredLocales)
    }

    data class Lookup(val value: String, val locale: String?)

    fun lookup(authored: String): Lookup {
        val key = reference.matchEntire(authored)?.groupValues?.get(1)
            ?: return Lookup(authored, null)
        for (locale in candidates) {
            val value = catalogs[locale]?.get(key)
            if (value != null && !blank.matches(value)) return Lookup(value, locale)
        }
        onMissingKey?.invoke(key)
        return Lookup("", null)
    }

    /** Resolve the current view and its tab or section labels. Child views render independently. */
    internal fun resolveView(document: JSONObject): JSONObject {
        val type = document.optString(keyName = "type", fallback = "")
        if (type.isEmpty() || type == "included" || type == "custom") return document
        val fields = displayFields[type].orEmpty() + accessibilityFields
        val resolved = resolveFields(document, fields)
        val nestedKey = when (type) {
            "list" -> "sections"
            "tabbedView" -> "tabs"
            else -> return resolved
        }
        var result = resolved
        for (key in resolved.keys()) {
            if (key.substringAfter(':') != nestedKey) continue
            val items = resolved.optJSONArray(key) ?: continue
            val translated = JSONArray()
            var changed = false
            for (index in 0 until items.length()) {
                val item = items.get(index)
                val next = if (item is JSONObject) resolveFields(item, titleField) else item
                changed = changed || next !== item
                translated.put(next)
            }
            if (changed) {
                if (result === resolved) result = JSONObject(resolved.toString())
                result.put(key, translated)
            }
        }
        return result
    }

    private fun resolveFields(descriptor: JSONObject, fields: Set<String>): JSONObject {
        var result = descriptor
        for (key in descriptor.keys()) {
            val field = key.removePrefix("ios:").removePrefix("android:")
            if (field !in fields) continue
            val authored = descriptor.opt(key) as? String ?: continue
            val localized = lookup(authored).value
            if (localized != authored) {
                if (result === descriptor) result = JSONObject(descriptor.toString())
                result.put(key, localized)
            }
        }
        return result
    }

    private fun candidateLocales(preferences: List<String>): List<String> {
        val result = linkedSetOf<String>()
        for (preference in preferences) {
            val segments = localeParts(preference)
            for (size in segments.size downTo 1) result.add(segments.take(size).joinToString("-"))
        }
        localeParts(sourceLocale).joinToString("-").takeIf { it.isNotEmpty() }?.let(result::add)
        return result.toList()
    }

    private fun localeParts(tag: String): List<String> {
        val input = tag.trim(' ', '\t', '\r', '\n').replace('_', '-').lowercase()
        val match = localeTag.matchEntire(input) ?: return emptyList()
        val (_, language, script, region, variants) = match.groupValues
        return (listOf(language, script.replaceFirstChar { it.uppercaseChar() }, region.uppercase()) +
            variants.split('-')).filter { it.isNotEmpty() }
    }

    private companion object {
        val reference = Regex("""\{\{([A-Za-z][A-Za-z0-9_-]*(?:\.[A-Za-z][A-Za-z0-9_-]*)*)\}\}""")
        val localeTag = Regex("""([a-z]{2,8})(?:-([a-z]{4}))?(?:-([a-z]{2}|[0-9]{3}))?((?:-(?:[a-z0-9]{5,8}|[0-9][a-z0-9]{3}))*)(?:-[0-9a-wy-z](?:-[a-z0-9]{2,8})+)*(?:-x(?:-[a-z0-9]{1,8})+)?""")
        val blank = Regex("""[\u0009-\u000d\u0020\u0085\u00a0\u1680\u2000-\u200a\u2028\u2029\u202f\u205f\u3000]*""")
        val accessibilityFields = setOf("accessibilityLabel", "accessibilityHint")
        val titleField = setOf("title")
        val displayFields = mapOf(
            "text" to setOf("text"),
            "link" to setOf("text"),
            "menu" to titleField,
            "navigationView" to setOf("barTitle"),
            "progressView" to setOf("label", "currentValueLabel"),
        )
    }
}
