package com.appversation.appstentcompose

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AppstentLocalizationTest {
    private val fixture = JSONObject(checkNotNull(javaClass.getResource("/localization-v1.json")).readText())
    private val catalogs = fixture.getJSONArray("catalogs").let { items ->
        (0 until items.length()).associate { index ->
            val item = items.getJSONObject(index)
            val strings = item.getJSONObject("strings")
            item.getString("locale") to strings.keys().asSequence().associateWith(strings::getString)
        }
    }

    private fun resolver(test: JSONObject, onMissingKey: ((String) -> Unit)? = null): AppstentLocalization {
        val preferences = test.getJSONArray("preferences")
        return AppstentLocalization(fixture.getString("sourceLocale"),
            (0 until preferences.length()).map(preferences::getString), catalogs, onMissingKey)
    }

    @Test
    fun sharedLookupCases() {
        val tests = fixture.getJSONArray("lookupCases")
        for (index in 0 until tests.length()) {
            val test = tests.getJSONObject(index)
            val name = test.getString("name")
            val expected = test.getJSONObject("expected")
            val candidates = test.getJSONArray("candidates")
            val missing = mutableListOf<String>()
            val localization = resolver(test, missing::add)
            val authored = test.getString("authored")
            val result = localization.lookup(authored)
            assertEquals(name, (0 until candidates.length()).map(candidates::getString), localization.candidates)
            assertEquals(name, expected.getString("value"), result.value)
            assertEquals(name, expected.opt("locale") as? String, result.locale)
            assertEquals(name, listOfNotNull(expected.opt("missingKey") as? String), missing)
            val view = JSONObject().put("type", "text").put("text", authored)
            assertEquals(name, expected.getString("value"), localization.resolveView(view).getString(keyName = "text"))
        }
    }

    @Test
    fun sharedDocumentCases() {
        val tests = fixture.getJSONArray("documentCases")
        for (index in 0 until tests.length()) {
            val test = tests.getJSONObject(index)
            val wrapper = test.getJSONObject("document")
            val base = test.optJSONObject("includes")?.getJSONObject(wrapper.getString("source"))
            val document = if (base == null) wrapper else {
                val state = resolveIncludedContentState(base, wrapper, null) as IncludedContentState.Loaded
                state.content
            }
            val expected = test.getJSONObject("expected").getJSONObject("android")
            val resolved = resolver(test).resolveView(document)
            for (key in expected.keys()) {
                val actual = if (expected.get(key) is JSONObject) resolved.getJSONObject(keyName = key) else resolved.getString(keyName = key)
                assertEquals(test.getString("name") + " / " + key, expected.get(key).toString(), actual.toString())
            }
        }
    }

    @Test
    fun localeChangesUseTheOriginalDescriptor() {
        val context = AppstentLocalization("en", listOf("fr"), catalogs)
        val document = JSONObject().put("type", "text").put("text", "{{checkout.heading}}")
        assertEquals("Commander", context.resolveView(document).getString(keyName = "text"))
        context.updatePreferredLocales(listOf("de"))
        assertEquals("Zur Kasse", context.resolveView(document).getString(keyName = "text"))
        assertEquals("{{checkout.heading}}", document.getString("text"))
    }
}
