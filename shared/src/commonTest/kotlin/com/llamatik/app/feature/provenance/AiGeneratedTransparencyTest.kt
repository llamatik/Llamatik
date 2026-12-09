package com.llamatik.app.feature.provenance

import com.llamatik.app.feature.chatbot.ui.shouldShowAiGeneratedIndicator
import com.llamatik.app.feature.chatbot.ui.textForCopy
import com.llamatik.app.feature.chatbot.viewmodel.ChatUiModel
import com.llamatik.app.localization.AvailableLanguages
import com.llamatik.app.localization.Localization
import com.llamatik.app.localization.translations.CatalanLocalization
import com.llamatik.app.localization.translations.ChineseLocalization
import com.llamatik.app.localization.translations.DeutschLocalization
import com.llamatik.app.localization.translations.EnglishLocalization
import com.llamatik.app.localization.translations.FrenchLocalization
import com.llamatik.app.localization.translations.HindiLocalization
import com.llamatik.app.localization.translations.ItalianLocalization
import com.llamatik.app.localization.translations.JapaneseLocalization
import com.llamatik.app.localization.translations.PersianLocalization
import com.llamatik.app.localization.translations.PortugueseLocalization
import com.llamatik.app.localization.translations.RussianLocalization
import com.llamatik.app.localization.translations.SpanishLocalization
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AiGeneratedTransparencyTest {
    private val bot = ChatUiModel.Author.bot
    private val me = ChatUiModel.Author.me

    @Test
    fun assistantMessagesShowIndicator() {
        assertTrue(shouldShowAiGeneratedIndicator(ChatUiModel.Message("Hello", bot)))
        assertTrue(shouldShowAiGeneratedIndicator(ChatUiModel.Message("", bot, imageRgba = ByteArray(4), imageWidth = 1, imageHeight = 1)))
        assertTrue(shouldShowAiGeneratedIndicator(ChatUiModel.Message("", bot, videoFrames = listOf(ByteArray(4)))))
    }

    @Test
    fun userMessagesNeverShowIndicator() {
        assertFalse(shouldShowAiGeneratedIndicator(ChatUiModel.Message("Hello", me)))
        assertFalse(shouldShowAiGeneratedIndicator(ChatUiModel.Message("", me, imageRgba = ByteArray(4), imageWidth = 1, imageHeight = 1)))
    }

    @Test
    fun emptyAssistantPlaceholderShowsNoIndicator() {
        assertFalse(shouldShowAiGeneratedIndicator(ChatUiModel.Message("", bot)))
    }

    @Test
    fun copiedAssistantTextCarriesDisclosure() {
        val copied = textForCopy(ChatUiModel.Message("Hello", bot), "AI generated")
        assertEquals("Hello\n\n— AI generated", copied)
    }

    @Test
    fun copiedUserTextIsUnchanged() {
        assertEquals("Hello", textForCopy(ChatUiModel.Message("Hello", me), "AI generated"))
    }

    private val all: List<Localization> = listOf(
        EnglishLocalization, SpanishLocalization, CatalanLocalization, ItalianLocalization,
        FrenchLocalization, DeutschLocalization, PortugueseLocalization, RussianLocalization,
        ChineseLocalization, HindiLocalization, PersianLocalization, JapaneseLocalization,
    )

    @Test
    fun allLanguagesProvideTransparencyStrings() {
        assertTrue(all.size == AvailableLanguages.entries.size)
        for (l in all) {
            assertTrue(l.aiGeneratedLabel.isNotBlank())
            assertTrue(l.aiGeneratedInfoText.isNotBlank())
            assertTrue(l.onboardingTransparencyNotice.isNotBlank())
            assertTrue(l.saveImageToGallery.isNotBlank())
        }
        // Translated, not left at the English default.
        assertTrue(all.filter { it !== EnglishLocalization }.all { it.onboardingTransparencyNotice != EnglishLocalization.onboardingTransparencyNotice })
    }

    @Test
    fun englishOnboardingNoticeStatesAiGeneratedAndInaccurate() {
        val n = EnglishLocalization.onboardingTransparencyNotice
        assertTrue("AI-generated" in n && "inaccurate" in n)
    }

    @Test
    fun onboardingNoLongerClaimsNothingIsEverSent() {
        for (l in all) {
            assertFalse("no data sent anywhere" in l.onboardingRunLLMsDescription)
            assertFalse("Everything stays on your device" in l.onboardingPrivacyControlDescription)
        }
        assertTrue("another Llamatik device" in EnglishLocalization.onboardingRunLLMsDescription)
    }
}
