/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.api.lyrics

enum class AiProtocol { OPENAI, ANTHROPIC, GEMINI }

enum class AiProviderGroup { GATEWAY, DIRECT, CUSTOM, SERVICE }

/** A translation model picked by hand in scripts/ai_models.json, best first. */
data class CuratedAiModel(
    val info: AiModelInfo,
    val structuredOutput: Boolean,
    val temperature: Boolean,
    /** Lowest effort the model accepts, "off" when the provider has a separate switch, null when nothing can be set. */
    val reasoningEffort: String?,
)

data class AiProviderPreset(
    val id: String,
    val group: AiProviderGroup,
    val protocol: AiProtocol = AiProtocol.OPENAI,
    /** Full request endpoint; Gemini endpoints may include a model or {model} placeholder. */
    val endpoint: String = "",
    val modelsDevId: String? = null,
    val editableEndpoint: Boolean = false,
    val supportsOAuth: Boolean = false,
    val publicModelList: Boolean = false,
    val mixedProtocols: Boolean = false,
    /** Free models work without an API key; a key stays optional for paid ones. */
    val keyless: Boolean = false,
) {
    val isAi: Boolean get() = group != AiProviderGroup.SERVICE

    val curatedModels: List<CuratedAiModel> get() = aiCuratedModels[id].orEmpty()

    val defaultModel: String get() =
        curatedModels
            .firstOrNull()
            ?.info
            ?.id
            .orEmpty()

    fun curatedModel(modelId: String): CuratedAiModel? = curatedModels.firstOrNull { it.info.id == modelId }

    val modelsEndpoint: String
        get() =
            endpoint
                .replace(Regex("/(chat/completions|messages)$"), "/models")
                .replace(Regex("/models/[^/]+:generateContent$"), "/models")

    fun isKeylessFreeModel(modelId: String): Boolean = keyless && curatedModel(modelId)?.info?.free == true

    /** Another hand-picked free model can take over when this one is busy or gone. */
    fun hasFreeAlternatives(modelId: String): Boolean =
        if (keyless) isKeylessFreeModel(modelId) else id == "OpenRouter" && modelId.endsWith(":free")

    fun allowsFreeModel(model: AiModelInfo): Boolean = model.free && (keyless || model.id.endsWith(":free"))
}

object AiProviderPresets {
    private const val LEGACY_CUSTOM = "Custom"

    val all: List<AiProviderPreset> =
        listOf(
            AiProviderPreset(
                "OpenRouter",
                AiProviderGroup.GATEWAY,
                endpoint = "https://openrouter.ai/api/v1/chat/completions",
                modelsDevId = "openrouter",
                supportsOAuth = true,
                publicModelList = true,
            ),
            AiProviderPreset(
                "OpenCodeZen",
                AiProviderGroup.GATEWAY,
                endpoint = "https://opencode.ai/zen/v1/chat/completions",
                modelsDevId = "opencode",
                publicModelList = true,
                mixedProtocols = true,
            ),
            AiProviderPreset(
                "OpenCodeGo",
                AiProviderGroup.GATEWAY,
                endpoint = "https://opencode.ai/zen/go/v1/chat/completions",
                modelsDevId = "opencode-go",
                publicModelList = true,
                mixedProtocols = true,
            ),
            AiProviderPreset(
                "Kilo",
                AiProviderGroup.GATEWAY,
                endpoint = "https://ai-gateway.kilo.ai/api/v1/chat/completions",
                publicModelList = true,
                keyless = true,
            ),
            AiProviderPreset(
                "Groq",
                AiProviderGroup.GATEWAY,
                endpoint = "https://api.groq.com/openai/v1/chat/completions",
                modelsDevId = "groq",
            ),
            AiProviderPreset(
                "OpenAI",
                AiProviderGroup.DIRECT,
                endpoint = "https://api.openai.com/v1/chat/completions",
                modelsDevId = "openai",
            ),
            AiProviderPreset(
                "Anthropic",
                AiProviderGroup.DIRECT,
                AiProtocol.ANTHROPIC,
                "https://api.anthropic.com/v1/messages",
                "anthropic",
            ),
            AiProviderPreset(
                "Gemini",
                AiProviderGroup.DIRECT,
                AiProtocol.GEMINI,
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-lite-latest:generateContent",
                "google",
            ),
            AiProviderPreset(
                "XAi",
                AiProviderGroup.DIRECT,
                endpoint = "https://api.x.ai/v1/chat/completions",
                modelsDevId = "xai",
            ),
            AiProviderPreset(
                "Mistral",
                AiProviderGroup.DIRECT,
                endpoint = "https://api.mistral.ai/v1/chat/completions",
                modelsDevId = "mistral",
            ),
            AiProviderPreset(
                "Inception",
                AiProviderGroup.DIRECT,
                endpoint = "https://api.inceptionlabs.ai/v1/chat/completions",
                modelsDevId = "inception",
                publicModelList = true,
            ),
            AiProviderPreset(
                "DeepSeek",
                AiProviderGroup.DIRECT,
                endpoint = "https://api.deepseek.com/v1/chat/completions",
                modelsDevId = "deepseek",
            ),
            AiProviderPreset(
                "Perplexity",
                AiProviderGroup.DIRECT,
                endpoint = "https://api.perplexity.ai/chat/completions",
                modelsDevId = "perplexity",
            ),
            AiProviderPreset(
                "OpenAI-compatible",
                AiProviderGroup.CUSTOM,
                endpoint = "https://api.openai.com/v1/chat/completions",
                editableEndpoint = true,
            ),
            AiProviderPreset(
                "Anthropic-compatible",
                AiProviderGroup.CUSTOM,
                AiProtocol.ANTHROPIC,
                "https://api.anthropic.com/v1/messages",
                editableEndpoint = true,
            ),
            AiProviderPreset(
                "Gemini-compatible",
                AiProviderGroup.CUSTOM,
                AiProtocol.GEMINI,
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-lite-latest:generateContent",
                editableEndpoint = true,
            ),
            AiProviderPreset("DeepL", AiProviderGroup.SERVICE),
            AiProviderPreset("DeepL (keyless)", AiProviderGroup.SERVICE),
            AiProviderPreset("Google Translate", AiProviderGroup.SERVICE),
        )

    /** Works without an account or API key, so first-time setup uses it. */
    val keylessDefault: AiProviderPreset get() = all.first { it.keyless }

    val defaultLyricsModel: String get() = all.first { it.id == "OpenRouter" }.defaultModel

    fun find(id: String): AiProviderPreset? {
        val resolved = if (id == LEGACY_CUSTOM) "OpenAI-compatible" else id
        return all.firstOrNull { it.id == resolved }
    }

    fun protocolFor(
        provider: String,
        baseUrl: String,
        model: String,
    ): AiProtocol {
        val preset = find(provider)
        return when {
            preset?.mixedProtocols == true -> if (model.startsWith("claude", ignoreCase = true)) AiProtocol.ANTHROPIC else AiProtocol.OPENAI
            preset != null && preset.protocol != AiProtocol.OPENAI -> preset.protocol
            provider.contains("anthropic", ignoreCase = true) || baseUrl.contains("anthropic.com") -> AiProtocol.ANTHROPIC
            provider.contains("gemini", ignoreCase = true) && !baseUrl.contains("/openai/") -> AiProtocol.GEMINI
            baseUrl.contains("generativelanguage.googleapis.com") && !baseUrl.contains("/openai/") -> AiProtocol.GEMINI
            else -> AiProtocol.OPENAI
        }
    }

    fun requestUrl(
        provider: String,
        baseUrl: String,
        model: String,
    ): String =
        if (find(provider)?.mixedProtocols == true && protocolFor(provider, baseUrl, model) == AiProtocol.ANTHROPIC) {
            baseUrl.replace(Regex("/chat/completions$"), "/messages")
        } else {
            baseUrl
        }
}
