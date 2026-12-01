package app.grammarfloat.pro.api

object ModelDefaults {
    fun forProvider(provider: Provider): String = when (provider) {
        Provider.ANTHROPIC -> "claude-haiku-5-5"
        Provider.OPENAI    -> "gpt-6-luna"
        Provider.GEMINI    -> "gemini-3.5-flash-lite"
        // Custom endpoints have no universal default; the user must supply one.
        Provider.OPENAI_COMPATIBLE -> ""
    }
}
