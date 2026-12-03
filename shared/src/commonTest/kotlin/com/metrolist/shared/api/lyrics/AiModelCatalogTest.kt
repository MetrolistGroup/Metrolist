package com.metrolist.shared.api.lyrics

import kotlin.test.Test
import kotlin.test.assertEquals

class AiModelCatalogTest {
    @Test
    fun aimlApiCatalogKeepsOnlyChatCompletionModels() {
        // Reduced from https://api.aimlapi.com/v1/models: one entry per endpoint type, without modalities.
        val body =
            """
            {"object":"list","data":[
              {"id":"openai/gpt-5.4-nano","type":"anthropic/messages","translatedFrom":"openai/chat-completions"},
              {"id":"openai/gpt-5.4-nano","type":"openai/chat-completions","info":{"name":"GPT-5.4 Nano","contextLength":400000}},
              {"id":"openai/gpt-5.4-nano","type":"openai/responses/submit","translatedFrom":"openai/chat-completions"},
              {"id":"google/gemini-3.1-flash-lite","type":"openai/chat-completions"},
              {"id":"google/gemini-3.1-flash-image","type":"openai/image-generations"},
              {"id":"google/veo-4","type":"internal/video-generations/submit"},
              {"id":"openai/text-embedding-3-small","type":"openai/embeddings"}
            ]}
            """.trimIndent()

        assertEquals(
            listOf("openai/gpt-5.4-nano", "google/gemini-3.1-flash-lite"),
            AiModelCatalog.parseOpenAiModels(body).map { it.id },
        )
    }
}
