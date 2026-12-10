package com.llamatik.app.feature.chatbot.model

/**
 * [this] with the model the user last loaded moved to the front, when there is one.
 *
 * After a restart the app loads the first downloaded model in the list. Without this, the catalog order
 * decided it, so a model chosen later in the list was replaced by the first one at every start.
 *
 * (The model downloaded on first launch is chosen for the device by [ModelChooser].)
 */
fun List<LlamaModel>.rememberedFirst(lastLoadedName: String?): List<LlamaModel> {
    if (lastLoadedName.isNullOrBlank()) return this
    val remembered = firstOrNull { it.name == lastLoadedName } ?: return this
    return listOf(remembered) + (this - remembered)
}
