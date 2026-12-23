package com.llamatik.app.localization

import androidx.compose.runtime.Composable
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

interface Localization {
    val appName: String

    val actionSettings: String
    val next: String
    val close: String
    val previous: String
    val welcome: String

    val backLabel: String
    val topAppBarActionIconDescription: String
    val home: String
    val news: String

    val onBoardingStartButton: String
    val onBoardingAlreadyHaveAnAccountButton: String
    val searchItems: String
    val backButton: String
    val search: String
    val noItemFound: String

    val homeLastestNews: String

    val noResultsTitle: String
    val noResultsDescription: String

    val greetingMorning: String
    val greetingAfternoon: String
    val greetingEvening: String
    val greetingNight: String

    val debugMenuTitle: String
    val featureNotAvailableMessage: String

    val onboardingPromoTitle1: String
    val onboardingPromoTitle2: String
    val onboardingPromoTitle3: String
    val onboardingPromoTitle4: String

    val onboardingPromoLine1: String
    val onboardingPromoLine2: String
    val onboardingPromoLine3: String
    val onboardingPromoLine4: String

    val feedItemTitle: String

    val loading: String
    val profileImageDescription: String
    val manuals: String
    val guides: String
    val workInProgress: String
    val dismiss: String
    val onboarding: String
    val about: String
    val chooseLanguage: String
    val change: String
    val language: String

    val viewAll: String
    val welcomeToThe: String

    val onboardingMainText: String
    val actionContinue: String
    val settingUpLlamatik: String
    val downloadingMainModels: String
    val progress: String
    val me: String

    val suggestion1: String
    val suggestion2: String
    val suggestion3: String
    val suggestion4: String
    val suggestion5: String
    val suggestion6: String
    val askMeAnything: String
    val stop: String
    val send: String
    val noModelSelected: String
    val current: String
    val select: String
    val delete: String
    val download: String
    val downloading: String
    val generateModels: String
    val generationSettings: String
    val temperature: String
    val maxTokens: String
    val topP: String
    val topK: String
    val repeatPenalty: String
    val contextLength: String
    val numThreads: String
    val useMmap: String
    val flashAttention: String
    val batchSize: String
    val apply: String

    val defaultSystemPrompt: String
    val downloadFinished: String

    val smolVLM256SystemPrompt: String
    val smolVLM500SystemPrompt: String

    val relevantContext: String
    val system: String
    val user: String
    val assistant: String
    val defaultSystemPromptRendererMessage: String

    val copy: String
    val paste: String

    val chatHistory: String
    val noChatsYet: String
    val temporaryChat: String
    val messages: String
    val temporaryChatExplanation: String
    val voiceInput: String
    val listening: String
    val transcribing: String
    val embedModels: String
    val sttModels: String
    val speak: String

    val vlmModels: String
    val imageGenerationModels: String
    val failedToDecodeImageError: String
    val imageGeneration: String
    val textGeneration: String
    val noEmbeddingModelLoaded: String
    val embeddingModelNotLoaded: String
    val recommended: String
    val pdfSelectFile: String
    val pdfExtractionError: String
    val pdfEmbedModelNeededWarning: String
    val pdfNoUsableChunksError: String
    val pdfFailedToComputeEmbeddingsError: String
    val pdfIndexedForRAG: String
    val pdfFailedToLoadPDFForRAG: String
    val failedToComputeEmbeddings: String
    val thereIsAProblemWithAI: String
    val iDontHaveEnoughInfoInSources: String
    val imageModeEnabledButNoModelLoadedError: String
    val visionModeEnabledButNoModelLoadedError: String
    val visionModelCannotAnalyzeImagesError: String
    val imageGenerationFailedError: String
    val imageGenerationError: String
    val videoGeneration: String
    val videoGenerationFailedError: String
    val videoGenerationError: String
    val modelMultilingual: String
    val modelEnglishOnly: String
    val modelImage: String
    val modelVideo: String
    val modelUnload: String
    val modelDownloadingCompanions: String
    val modelDownloadCompanions: String
    val modelSizeTotal: String
    val modelSizeModel: String
    val companionChooseTitle: String
    val companionChooseDescription: String
    val companionLabel: String
    val changeCompanion: String
    val newConversation: String
    val deleteConversation: String
    val strengthLabel: String
    val removeImage: String
    val loadPdfForRag: String
    val pickSourceImage: String
    val generatedVideo: String
    val generatedImage: String
    val videoFrame: String
    val restart: String
    val historyTitle: String
    val errorLabel: String
    val unknownError: String
    val downloadInvalidFile: String
    val downloadCancelled: String
    val downloadMissingOutputPath: String
    val downloadFailedGeneric: String
    val serverCouldNotConnect: String
    val webPreviewUnavailable: String
    val saveVideoToGallery: String
    val videoSavedToGallery: String
    val videoSaveError: String
    val allCachedModelsRemoved: String
    val settings: String
    val agentMode: String
    val agentModeDescription: String
    val agentModeInfoTitle: String
    val agentModeInfoMessage: String
    val settingsSectionAi: String
    val settingsSectionConnectivity: String
    val settingsSectionPreferences: String
    val settingsSectionPrivacy: String
    val settingsSectionHelp: String
    val gotIt: String
    val removeAllDownloadedModels: String
    val clearCachedModelsDialogTitle: String
    val clearCachedModelsDialogMessage: String
    val cancel: String
    val clear: String

    // Onboarding model choice (final page)
    val onboardingModelChoiceTitle: String
    val onboardingModelChoiceDescription: String
    val onboardingDownloadDefaultModel: String
    val onboardingBrowseCatalog: String
    val onboardingSkipForNow: String
    val onboardingNoModelEmptyState: String
    val onboardingNoModelEmptyStateAction: String

    val configure: String
    val open: String
    val modelsTitle: String

    val downloadFromUrl: String
    val importFromFile: String
    val loraAdapterModels: String
    val loraAdaptersHint: String
    val loraNeedsGenerateModel: String
    val loraLoadFailed: String
    val importFromFileUnsupported: String
    val modelUrlLabel: String
    val modelNameLabel: String
    val categoryLabel: String

    val newFolder: String
    val folderName: String
    val createFolder: String
    val moveToFolder: String
    val removeFromFolder: String
    val selectOrCreateFolder: String
    val noFolderName: String
    val chatsInFolder: String

    // Onboarding v2 — English defaults; individual translations can override
    val onboardingWelcomeSubtitle: String get() = "AI on your device. Private. Offline. Free."
    val onboardingPrivateLabel: String get() = "Private"
    val onboardingOfflineLabel: String get() = "Offline"
    val onboardingOpenSourceLabel: String get() = "Open Source"
    val onboardingRunLLMsDescription: String get() = "Run powerful AI models directly on your device — no internet required. Your prompts only leave the device if you choose to connect to another Llamatik device."
    val onboardingAIToolkitTitle: String get() = "Everything You Need"
    val onboardingAIToolkitDescription: String get() = "Chat, analyze images, transcribe audio, and process documents — all powered by local AI."
    val onboardingFeatureChat: String get() = "Chat"
    val onboardingFeatureImages: String get() = "Images"
    val onboardingFeatureSpeech: String get() = "Speech"
    val onboardingFeatureDocuments: String get() = "Documents"
    val onboardingBuiltForDevsTitle: String get() = "Transparent & Trustworthy"
    val onboardingBuiltForDevsDescription: String get() = "Llamatik is fully open source — anyone can see exactly how it works. No hidden code, no secret data collection."
    val onboardingPrivacyControlTitle: String get() = "Your Data, Your Rules"
    val onboardingPrivacyControlDescription: String get() = "Models run on your device by default. No accounts, no cloud, no tracking."
    val onboardingPrivacyBullet1: String get() = "Offline after setup"
    val onboardingPrivacyBullet2: String get() = "Nothing leaves your device unless you connect to another Llamatik device"
    val onboardingPrivacyBullet3: String get() = "Works without Wi-Fi or mobile data"

    // AI-generated content transparency — English defaults; translations override
    val aiGeneratedLabel: String get() = "AI generated"
    val aiGeneratedFilesInfoText: String get() = "Saved images and videos include AI-generated metadata (model name and time, never your prompt)."
    val visibleAiLabelTitle: String get() = "Visible AI label"
    val visibleAiLabelDescription: String get() = "Add an \"AI GENERATED\" label to images and videos you save."
    val aiGeneratedInfoDescription: String get() = "About AI-generated content"
    val aiGeneratedInfoText: String get() = "Responses are generated by an AI model, which runs on your device or on a Llamatik device you chose to connect to. They may be inaccurate."
    val onboardingTransparencyNotice: String get() = "Llamatik runs generative AI models. Content generated by these models is AI-generated and may be inaccurate."
    val saveImageToGallery: String get() = "Save image"
    val imageSavedToGallery: String get() = "Image saved to Gallery."
    val imageSaveError: String get() = "Failed to save image."
    val onboardingPrivacyBullet4: String get() = "No subscriptions, no sign-ups"
    val loadingModel: String get() = "Loading model…"
    val loadingModelDescription: String get() = "The AI model is initialising, it will be ready in a moment."

    val onboardingDownloadAIModelsTitle: String get() = "Almost There!"
    val onboardingDownloadAIModelsDescription: String get() = "To start chatting you need to download an AI model. It runs fully offline on your device. The default model is about 800MB — you can explore others in Settings later."
    val onboardingDownloadSizeInfo: String get() = "One-time download (~800MB)"
    val onboardingDownloadSizeGuide: String get() = "Once downloaded, the model runs entirely on your device with no internet required."
    val onboardingDownloadModelsButton: String get() = "Download Default Model"
    val onboardingDoItLaterButton: String get() = "Do It Later"
    val onboardingReadyTitle: String get() = "You're Ready!"
    val onboardingReadySubtitle: String get() = "Start exploring what local AI can do — everything runs on your device."
    val onboardingReadyBullet1: String get() = "Run AI offline, anytime"
    val onboardingReadyBullet2: String get() = "Chat, create, and explore"
    val onboardingReadyBullet3: String get() = "Your data stays private"
    val onboardingReadyBullet4: String get() = "Free and open source"
    val onboardingGetStartedButton: String get() = "Get Started"
    val onboardingSkip: String get() = "Skip"

    val aboutDescription: String get() = "Llamatik is a Kotlin Multiplatform AI app built on top of the open-source Llamatik library. It delivers powerful on-device AI across all supported platforms — fully offline, privacy-preserving, through a unified Kotlin API."
    val aboutPoweredByTitle: String get() = "Powered by"
    val aboutLibraryTitle: String get() = "Built on the Llamatik Library"
    val aboutLicenseLabel: String get() = "MIT License · Open Source"
    val aboutLlmEngine: String get() = "LLM inference"
    val aboutSttEngine: String get() = "Speech-to-Text"
    val aboutImageEngine: String get() = "Image Generation"
    val aboutCorePkg: String get() = "Native inference bindings"
    val aboutSdkPkg: String get() = "AI SDK · Agent Framework · Assistant"

    // Server connection
    val serverSettingsTitle: String get() = "Server Connection"
    val serverConnected: String get() = "Connected"
    val serverDisconnect: String get() = "Disconnect"
    val serverConnect: String get() = "Connect"
    val serverConnecting: String get() = "Connecting…"
    val serverDiscoverSection: String get() = "Discover on Network"
    val serverDiscoverDescription: String get() = "Scan your local network for Llamatik servers"
    val serverDiscovering: String get() = "Scanning for servers…"
    val serverScan: String get() = "Scan"
    val serverNoNodesFound: String get() = "No servers found yet"
    val serverManualSection: String get() = "Add Manually"
    val serverHostLabel: String get() = "IP Address"
    val serverPortLabel: String get() = "Port"
    val serverNameLabel: String get() = "Name (optional)"
    val serverSavedSection: String get() = "Saved Servers"
    val serverCapabilitiesLabel: String get() = "Available capabilities"
    val serverCapabilityVision: String get() = "Vision"
    val serverCapabilityAudio: String get() = "Audio"
    val serverFallbackTitle: String get() = "Server Unavailable"
    val serverFallbackMessage: String get() = "The server did not respond. Would you like to generate locally instead?"
    val serverFallbackConfirm: String get() = "Use Local"
    val serverFallbackDismiss: String get() = "Cancel"
    val serverGeneratingOnServer: String get() = "Generating on server…"
    val serverConnectionSettings: String get() = "Connect to Server"
    val serverNoModelLoaded: String get() = "Server connected but no text model loaded — generating locally"
    val serverUnreachableForGeneration: String get() = "Could not reach server — generating locally"
    val serverUnencryptedWarningTitle: String get() = "Connection not encrypted"
    val serverUnencryptedWarningMessage: String get() =
        "Messages sent to the server travel over the network without encryption, so they are not 100% secure. " +
            "Anyone on the same network could potentially read them. Be careful about what you send, " +
            "and avoid sharing passwords or sensitive personal information."
    val serverUnencryptedWarningConfirm: String get() = "I understand, connect"

    // Share this device (embedded server)
    val shareDeviceTitle: String get() = "Share this device"
    val diagnosticsTitle: String get() = "Share diagnostics"
    val diagnosticsDescription: String get() = "Send crash reports and basic usage statistics to help improve Llamatik. Off by default. Does not include your prompts, chats, documents or voice."
    val privacyPolicy: String get() = "Privacy policy"
    val shareDeviceSubtitleOn: String get() = "Sharing on"
    val shareDeviceDescription: String get() =
        "Let other Llamatik devices on your network send prompts to this device and use the models you have loaded. " +
            "Each device must be approved by you first."
    val shareDeviceSwitch: String get() = "Share this device"
    val shareDeviceUnsupported: String get() = "Sharing this device isn't available on this platform. You can still connect to other devices."
    val shareDeviceAddress: String get() = "Other devices can connect to"
    val shareDeviceStarting: String get() = "Starting…"
    val shareDeviceError: String get() = "Could not start sharing"
    val shareDeviceModelsSection: String get() = "Shared models"
    val shareDeviceNoModel: String get() = "No model loaded. Load one in the Models tab so others can use it."
    val shareDeviceTextModel: String get() = "Text"
    val shareDeviceEmbeddingModel: String get() = "Embeddings"
    val shareDeviceRequests: String get() = "Requests served"
    val shareDeviceActiveRequests: String get() = "Active now"
    val shareDeviceSpeed: String get() = "Speed"

    // Agent suitability chips in the model list.
    val modelAgentRecommended: String get() = "Agent: recommended"
    val modelAgentBasic: String get() = "Agent: basic"
    val modelAgentNotSuitable: String get() = "Not for agent"
    val modelRecommendedForDevice: String get() = "Recommended for this device"
    val modelLicenseRestricted: String get() = "Non-commercial license"

    // Importing a model from a Hugging Face link ("Use this model, Llamatik").
    val hfImportTitle: String get() = "Import from Hugging Face"
    val hfImportLoading: String get() = "Looking up the model…"
    val hfImportChooseFile: String get() = "Choose a file"
    val hfImportSize: String get() = "Download size"
    val hfImportInstalled: String get() = "This model is already installed."
    val hfImportInList: String get() = "This model is in your list but has not been downloaded."
    val hfImportFits: String get() = "Fits this device"
    val hfImportTooBig: String get() = "May be too large for this device"
    val hfImportDownload: String get() = "Download model"
    val hfImportCancel: String get() = "Cancel"
    val hfImportOpenExisting: String get() = "Open existing model"
    val hfImportOpenModels: String get() = "Open models"
    val hfImportLoadModel: String get() = "Load model"
    val hfImportDownloading: String get() = "Downloading in the background. You can close this screen."
    val hfImportDone: String get() = "Downloaded. The model is now in your list."
    val hfImportRetry: String get() = "Try again"
    val hfImportClose: String get() = "Close"
    val hfImportErrorNotFound: String get() = "That model was not found on Hugging Face."
    val hfImportErrorGated: String get() = "This model needs you to accept its terms on Hugging Face first, so Llamatik cannot download it."
    val hfImportErrorPrivate: String get() = "This model is private."
    val hfImportErrorUnavailable: String get() = "Could not reach Hugging Face. Check your connection and try again."
    val hfImportErrorNoGguf: String get() = "This repository has no GGUF files, the format Llamatik runs."
    fun hfImportErrorFileNotFound(file: String): String = "The file from the link is not in this repository: $file"
    val hfImportErrorFileNotSupported: String get() = "That file cannot be run on its own, for example a vision projector or one part of a split model."
    val hfImportErrorUnsupportedKind: String get() = "Llamatik cannot import this kind of model yet."
    val hfImportErrorInvalidLink: String get() = "This is not a valid Llamatik model link."
    fun hfImportFiles(count: Int): String = "$count files"

    // Agent web search (opt-in). English defaults; translations override.
    val kvCacheTitle: String get() = "Remember chats"
    val kvCacheDescription: String get() = "Keeps each chat's model memory on this device, so reopening a chat continues instantly instead of re-reading it."
    val kvCacheClear: String get() = "Clear saved chat memory"
    val kvCacheCleared: String get() = "Saved chat memory cleared"
    val webSearchTitle: String get() = "Web search"
    val webSearchDescription: String get() = "Lets the assistant search the internet and read web pages. Search text is sent to the search engine."
    val webSearchEngine: String get() = "Search engine"
    val webSearchSources: String get() = "Sources"
    val agentModelFormatWarning: String get() = "This model doesn't reliably support tools or web search: it didn't answer in the expected format, so the request was interpreted from its text. The result may be wrong. A larger model usually works better."
    val agentUnverifiedLinksWarning: String get() = "Some links in this answer were not found by searching the web, so they may not exist or may lead to other pages. Check them before relying on them. Turn on web search in Settings to look things up."
    val webSearchFailed: String get() = "The web search didn't work, so I have nothing to show. I won't guess an answer."
    val webAccessDeclined: String get() = "Web access was declined, so nothing was looked up."
    val webSearchDuckDuckGo: String get() = "DuckDuckGo"
    val webSearchBrave: String get() = "Brave Search"
    val webSearchBraveKeyLabel: String get() = "Brave Search API key"
    val webSearchBraveKeyHelp: String get() = "Without a key, DuckDuckGo is used."
    val webSearchSearxng: String get() = "SearXNG"
    val webSearchSearxngUrlLabel: String get() = "SearXNG address"
    val webSearchSearxngHelp: String get() = "Address of your own SearXNG server, for example http://192.168.1.10:8080. It must allow JSON results (search, formats, json in its settings.yml). Without an address, DuckDuckGo is used."
    val webSearchReadPages: String get() = "Read result pages"
    val webSearchReadPagesHelp: String get() = "Opens the top results to read their text, which gives better answers. Those sites see this device's IP address."
    val webSearchConsentTitle: String get() = "Allow web access?"
    fun webSearchConsentMessage(destination: String, detail: String, isSearch: Boolean): String =
        if (isSearch) {
            "The assistant wants to search the web for \u201c$detail\u201d.\n\nYour search text will be sent to $destination."
        } else {
            "The assistant wants to read this page:\n$detail\n\nYour device will connect to $destination to download it."
        }
    val webSearchConsentPrivacy: String get() = "This uses the internet, so it is no longer fully on-device. The search engine and the sites involved can see your IP address and what is requested. Only the search text or page address is sent, never your chat history or files. Web pages can be wrong or try to mislead the assistant."
    val webSearchConsentReadsPages: String get() = "To answer, a few of the result pages will also be downloaded and read, so those sites will see this device's IP address."
    val webSearchConsentAllowAlways: String get() = "Always allow"
    val webSearchConsentAllowOnce: String get() = "Just this time"
    val webSearchConsentDeny: String get() = "Don't allow"
    val shareDevicePendingTitle: String get() = "Allow this device?"
    val shareDevicePendingMessage: String get() = "wants to use this device's models."
    val shareDeviceAllow: String get() = "Allow"
    val shareDeviceDeny: String get() = "Deny"
    val shareDeviceApprovedSection: String get() = "Approved devices"
    val shareDeviceNoDevices: String get() = "No devices approved yet"
    val shareDeviceRevoke: String get() = "Revoke"
    val shareDevicePortLabel: String get() = "Port"
    val shareDeviceWarning: String get() =
        "Traffic between devices is not encrypted. Only approve devices you trust on a network you trust. " +
            "Generating for others uses your battery and may heat the device."
    val shareDeviceStatusIdle: String get() = "Sharing · no devices connected"
    val shareDeviceStatusConnected: String get() = "Sharing · {count} connected"
    val shareDeviceStatusGenerating: String get() = "Sharing · {count} connected · generating for them"
    val shareDeviceStatusChipIdle: String get() = "Sharing this device, nobody connected"
    val shareDeviceStatusChipConnected: String get() = "{count} connected to this device"
    val shareDeviceStatusChipGenerating: String get() = "Generating for another device"
    val serverWaitingForApproval: String get() = "Waiting for approval on the other device…"
    val serverPairingDenied: String get() = "The other device denied access"
    val serverPairingExpired: String get() = "The request was not approved in time"
}

enum class AvailableLanguages {
    DE,
    EN,
    ES,
    IT,
    FR,
    RU,
    CN,
    PT,
    HI,
    FA,
    JA,
    CA;

    companion object {
        val languages = listOf(EN, ES, IT, FR, DE, RU, CN, PT, HI, FA, JA, CA)
    }
}

expect fun getCurrentLanguage(): AvailableLanguages

@Composable
expect fun SetLanguage(language: AvailableLanguages)

fun getCurrentLocalization() = when (getCurrentLanguage()) {
    AvailableLanguages.EN -> EnglishLocalization
    AvailableLanguages.ES -> SpanishLocalization
    AvailableLanguages.IT -> ItalianLocalization
    AvailableLanguages.FR -> FrenchLocalization
    AvailableLanguages.DE -> DeutschLocalization
    AvailableLanguages.RU -> RussianLocalization
    AvailableLanguages.CN -> ChineseLocalization
    AvailableLanguages.PT -> PortugueseLocalization
    AvailableLanguages.HI -> HindiLocalization
    AvailableLanguages.FA -> PersianLocalization
    AvailableLanguages.JA -> JapaneseLocalization
    AvailableLanguages.CA -> CatalanLocalization
}

fun getLanguageCode(): String? {
    return when (getCurrentLanguage()) {
        AvailableLanguages.EN -> "en"
        AvailableLanguages.ES -> "es"
        AvailableLanguages.IT -> "it"
        AvailableLanguages.FR -> "fr"
        AvailableLanguages.DE -> "de"
        AvailableLanguages.RU -> "ru"
        AvailableLanguages.CN -> "zh"
        AvailableLanguages.PT -> "pt"
        AvailableLanguages.HI -> "hi"
        AvailableLanguages.FA -> "fa"
        AvailableLanguages.JA -> "ja"
        AvailableLanguages.CA -> "ca"
    }
}

fun getLanguageName(): String? {
    return when (getCurrentLanguage()) {
        AvailableLanguages.EN -> null
        AvailableLanguages.ES -> "Spanish"
        AvailableLanguages.IT -> "Italian"
        AvailableLanguages.FR -> "French"
        AvailableLanguages.DE -> "German"
        AvailableLanguages.RU -> "Russian"
        AvailableLanguages.CN -> "Chinese"
        AvailableLanguages.PT -> "Portuguese"
        AvailableLanguages.HI -> "Hindi"
        AvailableLanguages.FA -> "Persian"
        AvailableLanguages.JA -> "Japanese"
        AvailableLanguages.CA -> "Catalan"
    }
}

val AvailableLanguages.displayName: String
    get() = when (this) {
        AvailableLanguages.EN -> "English"
        AvailableLanguages.ES -> "Español"
        AvailableLanguages.IT -> "Italiano"
        AvailableLanguages.FR -> "Français"
        AvailableLanguages.DE -> "Deutsch"
        AvailableLanguages.RU -> "Русский"
        AvailableLanguages.CN -> "中文"
        AvailableLanguages.PT -> "Português"
        AvailableLanguages.HI -> "हिन्दी"
        AvailableLanguages.FA -> "فارسی"
        AvailableLanguages.JA -> "日本語"
        AvailableLanguages.CA -> "Català"
    }
