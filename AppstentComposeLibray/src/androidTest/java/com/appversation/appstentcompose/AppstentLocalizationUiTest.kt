package com.appversation.appstentcompose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppstentLocalizationUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun localizedArabicTextWrapsAndExposesSpokenLabelInRtlLayout() {
        val body = "راجع عناصر طلبك وعنوان التوصيل وطريقة الدفع قبل تأكيد الشراء. يمكنك الرجوع إلى السلة لتعديل طلبك في أي وقت."
        val label = "فتح تفاصيل الطلب"
        val hint = "يعرض محتويات الطلب"
        val localization = AppstentLocalization(
            sourceLocale = "en",
            preferredLocales = listOf("ar"),
            catalogs = mapOf("ar" to mapOf("checkout.body" to body, "checkout.label" to label, "checkout.hint" to hint)),
        )
        val descriptor = JSONObject(
            """
            {"type":"vStack","spacing":16,"views":[
                {"type":"text","text":"{{checkout.body}}"},
                {"type":"hStack","spacing":24,"views":[
                    {"type":"link","text":"التفاصيل","url":"https://example.com",
                     "accessibilityLabel":"{{checkout.label}}","accessibilityHint":"{{checkout.hint}}"},
                    {"type":"text","text":"السلة"}
                ]}
            ]}
            """.trimIndent(),
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Box(Modifier.width(220.dp)) {
                    AppstentView(descriptor, localization = localization)
                }
            }
        }

        val paragraph = composeRule.onNodeWithText(body).assertIsDisplayed().getUnclippedBoundsInRoot()
        val link = composeRule.onNodeWithContentDescription("$label. $hint").assertIsDisplayed().getUnclippedBoundsInRoot()
        val cart = composeRule.onNodeWithText("السلة").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue((paragraph.right - paragraph.left) <= 221.dp)
        assertTrue((paragraph.bottom - paragraph.top) > (cart.bottom - cart.top) * 2f)
        assertTrue(link.left > cart.right)
    }
}
