package com.llamatik.app.feature.chatbot.model

/**
 * Split GGUF files. A large model is published as `name-00001-of-00003.gguf`, `name-00002-of-00003.gguf`, ...
 * The engine is given the first one and finds the others by building their names from it, so they have to
 * sit in the same folder under exactly these names.
 */
object SplitGguf {
    data class Part(val prefix: String, val index: Int, val count: Int)

    private val pattern = Regex("""^(.+)-(\d{5})-of-(\d{5})\.gguf$""", RegexOption.IGNORE_CASE)

    fun parse(fileName: String): Part? =
        pattern.find(fileName)?.let { Part(it.groupValues[1], it.groupValues[2].toInt(), it.groupValues[3].toInt()) }

    /** The file name in a download address, without its query. */
    fun fileNameOf(url: String): String = url.substringBefore('?').substringBefore('#').substringAfterLast('/')

    /** The folder a split model's files are kept in, under the models folder. */
    fun folderName(modelName: String): String = modelName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64)

    private fun name(prefix: String, index: Int, count: Int) =
        "$prefix-${index.toString().padStart(5, '0')}-of-${count.toString().padStart(5, '0')}.gguf"

    /**
     * The paths of all shards, from the path of the first one. A path that is not a shard gives just itself,
     * so this is safe to call for any model.
     */
    fun shardPaths(firstShardPath: String): List<String> {
        val cut = maxOf(firstShardPath.lastIndexOf('/'), firstShardPath.lastIndexOf('\\'))
        val dir = firstShardPath.substring(0, cut + 1)
        val part = parse(firstShardPath.substring(cut + 1)) ?: return listOf(firstShardPath)
        return (1..part.count).map { dir + name(part.prefix, it, part.count) }
    }

    /**
     * Whether [urls] are exactly the shards 1 to N of one model, in order, as the catalog must list them.
     * A single file is trivially consistent.
     */
    fun isConsistent(urls: List<String>): Boolean {
        if (urls.size <= 1) return urls.isNotEmpty()
        val parts = urls.map { parse(fileNameOf(it)) ?: return false }
        return parts.all { it.count == urls.size && it.prefix == parts.first().prefix } &&
            parts.map { it.index } == (1..urls.size).toList()
    }
}
