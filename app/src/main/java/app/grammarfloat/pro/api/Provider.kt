package app.grammarfloat.pro.api

enum class Provider(val displayName: String) {
    ANTHROPIC("Anthropic Claude"),
    OPENAI("OpenAI GPT"),
    GEMINI("Google Gemini"),
    OPENAI_COMPATIBLE("Custom (OpenAI-compatible)")
}
