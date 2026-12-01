# Changelog

All notable changes to GrammarFloat are documented in this file.

## How this file is used

The release workflow reads **only** the section whose heading matches the version in the tag:

- Tag `v2.6.0--release` -> the `## 2.6.0` section is published as the GitHub Release body.
- `## Unreleased` and every other section are ignored by a release.
- If there is no matching section, the release falls back to GitHub's auto-generated notes.
- The heading itself is not published, only the content below it.
- Keep entries short and user-facing, in `- ` bullet form. Use `### Added`, `### Changed`,
  `### Fixed`, `### Removed` to group them if you like.

### Before you tag

1. Move the relevant bullets from `## Unreleased` into a new `## <version>` section.
2. Leave `## Unreleased` at the top for the next cycle.
3. Push the tag: `git tag v<version>--release && git push origin v<version>--release`.

If you re-run the workflow for an existing release, the release notes are refreshed from
this file as long as the section exists.

## Unreleased

### Added
- Custom OpenAI-compatible provider: use OpenRouter, Groq, Together, DeepSeek, Mistral, xAI, Sarvam AI, Ollama, LM Studio, vLLM, or any other `/chat/completions` endpoint by entering a base URL and model ID.
- Reasoning effort setting for every provider, mapped to each API's native field: OpenAI `reasoning.effort`, Anthropic `output_config.effort`, Gemini `thinking_level`/`thinkingConfig.thinkingBudget`, and custom `reasoning_effort`. Levels are filtered per provider (for example, Anthropic has no "none" and Gemini has no "max"). Grammar checks default to the fastest sensible level: `none` for OpenAI's `gpt-6-luna`, `low` for Anthropic, and `minimal` for Gemini.

### Fixed
- Local HTTP endpoints (Ollama, LM Studio, vLLM) now work on Android 9+ via a network security config.
- Truncated model output is reported as an error instead of silently replacing text with an incomplete correction.

<!--
Add entries here as you work. Example:

### Added
- Voice input for the floating bubble

### Fixed
- Crash when the API key is missing
-->

## 2.5.9

### Added
- CI workflow on github actions

### Fixed
- Updated new defaults model
