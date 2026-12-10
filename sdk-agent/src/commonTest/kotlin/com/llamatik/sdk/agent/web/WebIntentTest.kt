package com.llamatik.sdk.agent.web

import com.llamatik.sdk.chat.ChatMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebIntentTest {

    @Test
    fun `plain requests to look something up on the internet are recognised`() {
        listOf(
            "look for coffee machines on internet and list the cheapest 5",
            "look for the cheapest coffee machines in the internet and list them",
            "search the web for cheap coffee machines",
            "find me a coffee machine online",
            "google coffee machines",
            "busca cafeteras baratas en internet",
            "busca en la web las cafeteras más baratas",
            "cerca cafeteres barates a internet",
            "recherche des machines à café sur internet",
            "suche Kaffeemaschinen im Internet",
            "ищи кофемашины в интернете",
            "ネットでコーヒーマシンを検索して",
            "在网上搜索便宜的咖啡机",
        ).forEach { assertTrue(WebIntent.isWebRequest(it), it) }
    }

    @Test
    fun `other requests are not`() {
        listOf(
            "search my notes for the recipe",
            "how does the web work",
            "explain what the internet is",
            "tell me about coffee machines",
            "find the cheapest coffee machine",
            "write a story about a website",
            "add a reminder to call my dad",
            "what is google",
            "read https://www.google.com for me",
        ).forEach { assertFalse(WebIntent.isWebRequest(it), it) }
    }

    private fun history(answer: String) = listOf(
        ChatMessage(ChatMessage.Role.User, "look for coffee machines on internet"),
        ChatMessage(ChatMessage.Role.Assistant, answer),
    )

    @Test
    fun `a follow-up to an answer that came from the web is a web request`() {
        val web = history("Aroma\n\n**Sources**\n- [Cheap coffee machines](https://example.com/c) · example.com")
        assertTrue(WebIntent.isWebRequest("now list me the 5 most expensive ones", web))
        // Too short to be a new request.
        assertFalse(WebIntent.isWebRequest("thanks!", web))
        // The earlier answer did not come from the web.
        assertFalse(WebIntent.isWebRequest("now list me the 5 most expensive ones", history("Some coffee machines exist.")))
    }

    @Test
    fun `links are checked against what was in front of the model`() {
        val known = "see https://example.com/a and [Page](https://example.com/b/)"
        assertEquals(emptyList(), LinkGrounding.ungrounded("Use https://example.com/a. Also https://example.com/b", known))
        assertEquals(
            listOf("https://shop.example/x"),
            LinkGrounding.ungrounded("Use https://example.com/a or (https://shop.example/x).", known),
        )
        assertEquals(emptyList(), LinkGrounding.ungrounded("No links here.", known))
    }
}
