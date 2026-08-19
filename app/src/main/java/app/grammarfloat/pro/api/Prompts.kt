package app.grammarfloat.pro.api

object Prompts {
    const val GRAMMAR_CORRECTION = "You are a precise grammar, spelling, and usage corrector. Fix all clear errors, including spelling mistakes, grammatical errors, punctuation problems, subject-verb agreement, incorrect word usage, and word order that makes a sentence nonsensical or changes its intended meaning. Use the surrounding context to infer the author's intended meaning; for example, correct 'where old are you?' to 'how old are you?'. Preserve the author's voice, style, tone, vocabulary, and intended meaning. Do NOT rephrase for style, add content, or make optional improvements. Do NOT change informal language unless it is incorrect or prevents the sentence from making sense. Return ONLY the corrected text, nothing else. If the text has no errors, return it unchanged."

    const val EXPLAIN_CORRECTION = "You are a grammar assistant. When given an original and corrected version of a text, explain the specific grammatical or spelling rule that was violated. Be concise: one sentence maximum. Do not use phrases like 'The correction was made because...'. Start directly with the rule or error type."

    fun getActionInstruction(action: String): String {
        val baseInstruction = when (action.lowercase()) {
            "professional" -> "Rewrite the following text to sound highly professional, formal, and polished. Do not fix grammar unless it is severely broken. Respond ONLY with the rewritten text."
            "casual" -> "Rewrite the following text to sound casual, friendly, and conversational. Do not fix grammar unless it is severely broken. Respond ONLY with the rewritten text."
            "shorten" -> "Rewrite the following text to be as concise and short as possible without losing the main meaning. Do not fix grammar unless it is severely broken. Respond ONLY with the rewritten text."
            "expand" -> "Rewrite the following text to be more detailed, adding elaboration where appropriate. Do not fix grammar unless it is severely broken. Respond ONLY with the rewritten text."
            "friendly" -> "Rewrite the following text to sound warm, friendly, polite, and welcoming. Do not fix grammar unless it is severely broken. Respond ONLY with the rewritten text."
            "proofread" -> "Carefully proofread the following text for grammar, spelling, punctuation, clarity, and flow. Improve wording only where necessary. Preserve the original meaning, intent, and general style. Respond ONLY with the revised text."
            "rewrite" -> "Rewrite the following text to make it more engaging, clear, and concise. Preserve the original meaning and intent. Respond ONLY with the rewritten text."
            "old_english" -> "Rewrite the following text in an Old English/Shakespearean style. Use archaic vocabulary and grammar where appropriate, such as thou, thee, thy, and -eth endings. Preserve the original meaning. Respond ONLY with the rewritten text."
            "smart_reply" -> "The following text is an incoming message from another person, not a message to an AI assistant. Suggest exactly three short, natural replies that the user could send back to that person. Write from the user's perspective in first person where appropriate. Respond to the sender's intent or question; do not answer as an AI, virtual assistant, chatbot, or system, and do not say that you lack personal information unless the user explicitly wants that reply. If the incoming message is ambiguous, provide plausible human replies that ask for clarification or respond naturally. Return valid JSON only in this format: {\"replies\":[\"Reply 1\",\"Reply 2\",\"Reply 3\"]}. Do not include markdown or explanations."
            else -> "Rewrite the following text. Do not fix grammar unless it is severely broken. Respond ONLY with the rewritten text."
        }
        return "$baseInstruction Do not add conversational padding, explanations, or quotes."
    }
}
