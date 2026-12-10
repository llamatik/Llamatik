package com.llamatik.app.feature.chatbot.model

/**
 * The text model downloaded on first launch. It has to work as the agent, so it is a Qwen 2.5 Instruct,
 * which follows the JSON tool format far better than the small Gemma models.
 *
 * Phones get the 1.5B model (about 1.1 GB); desktop and the browser get the 3B model (about 2.1 GB),
 * which is noticeably more reliable. Browsers have less memory and no GPU, so the larger default is
 * the part to revisit if it proves too slow there.
 */
object DefaultGenerateModel {
    const val MOBILE = "Qwen 2.5 1.5B Instruct Q4 KM"
    const val DESKTOP_AND_WEB = "Qwen 2.5 3B Instruct Q4 KM"

    fun nameFor(isMobile: Boolean): String = if (isMobile) MOBILE else DESKTOP_AND_WEB
}

/**
 * [this] with the model the user last loaded moved to the front, when there is one.
 *
 * After a restart the app loads the first downloaded model in the list. Without this, the catalog order
 * decided it, so a model chosen later in the list was replaced by the first one at every start.
 */
fun List<LlamaModel>.rememberedFirst(lastLoadedName: String?): List<LlamaModel> {
    if (lastLoadedName.isNullOrBlank()) return this
    val remembered = firstOrNull { it.name == lastLoadedName } ?: return this
    return listOf(remembered) + (this - remembered)
}
