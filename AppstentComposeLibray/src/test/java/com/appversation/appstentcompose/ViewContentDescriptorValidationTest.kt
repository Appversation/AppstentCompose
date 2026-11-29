package com.appversation.appstentcompose

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class ViewContentDescriptorValidationTest {
    @Test
    fun platformAliasesAndNestedValuesResolveBeforeReading() {
        val descriptor = JSONObject("""
            {"schemaVersion":"1.0.0","type":"text","text":"Base","ios:text":"Apple",
             "textAlignment":"leading","android:text_alignment":"trailing",
             "width":32,"android:width":null,
             "shadow":{"radius":2,"android:radius":8},
             "tapHandlerData":{"items":[{"percent_width":0.5,"android:percentWidth":null,"android:percent_width":0.8}]}}
        """.trimIndent())
        validateViewContentDescriptor(descriptor)
        assertEquals("Base", descriptor.getString(keyName = "text"))
        assertEquals("trailing", descriptor.getString(keyName = "textAlignment"))
        assertFalse(descriptor.has(keyName = "width"))
        val shadow = descriptor.optPlatformValue("shadow") as JSONObject
        assertEquals(8, shadow.getInt("radius"))
        val payloadItem = descriptor.getJSONObject(keyName = "tapHandlerData")
            .getJSONArray("items").getJSONObject(0)
        assertEquals(JSONObject.NULL, payloadItem.get("percent_width"))
        assertEquals(2, descriptor.getJSONObject("shadow").getInt("radius"))

        descriptor.put("android:text", JSONObject.NULL)
        assertThrows(ViewContentDescriptorException::class.java) {
            validateViewContentDescriptor(descriptor)
        }
    }

    @Test
    fun unversionedDescriptorsRetainPermissiveParsing() {
        validateViewContentDescriptor(JSONObject().put("views", JSONArray().put(JSONObject())))
    }

    @Test
    fun nestedMissingTypeReportsDescriptorPath() {
        val descriptor = JSONObject()
            .put("schemaVersion", "1.0.0")
            .put("type", "vStack")
            .put(
                "views",
                JSONArray()
                    .put(JSONObject().put("type", "divider"))
                    .put(JSONObject().put("text", "Missing type")),
            )

        val error = assertThrows(ViewContentDescriptorException::class.java) {
            validateViewContentDescriptor(descriptor)
        }

        assertEquals("$.views[1].type", error.descriptorPath)
        assertEquals("$.views[1].type: Missing required property", error.message)
    }

    @Test
    fun malformedSectionReportsStructuralPath() {
        val descriptor = JSONObject()
            .put("schemaVersion", "1.0.0")
            .put("type", "list")
            .put("sections", JSONArray().put(JSONObject().put("title", "Section")))

        val error = assertThrows(ViewContentDescriptorException::class.java) {
            validateViewContentDescriptor(descriptor)
        }

        assertEquals("$.sections[0].views", error.descriptorPath)
    }

    @Test
    fun tabMissingContentReportsTabPath() {
        val descriptor = JSONObject()
            .put("schemaVersion", "1.0.0")
            .put("type", "tabbedView")
            .put("tabs", JSONArray().put(JSONObject().put("title", "First")))

        val error = assertThrows(ViewContentDescriptorException::class.java) {
            validateViewContentDescriptor(descriptor)
        }

        assertEquals("$.tabs[0].tabContent", error.descriptorPath)
    }

    @Test
    fun validVersionedDescriptorPassesRecursiveValidation() {
        val descriptor = JSONObject()
            .put("schemaVersion", "1.0.0")
            .put("type", "vStack")
            .put(
                "views",
                JSONArray()
                    .put(JSONObject().put("type", "text").put("text", "Hello"))
                    .put(
                        JSONObject()
                            .put("type", "gradientView")
                            .put("colors", JSONArray().put("#000000")),
                    ),
            )

        validateViewContentDescriptor(descriptor)
    }
}
