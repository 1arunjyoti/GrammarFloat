# Security Policy

## Supported Versions

| Version | Supported          |
|---------|--------------------|
| Latest  | :white_check_mark: |

## Reporting a Vulnerability

If you discover a security vulnerability in GrammarFloat, **please do not open a public issue**.

Instead, report it privately via **GitHub Security Advisories**:

1. Go to the [Security Advisories](https://github.com/1arunjyoti/GrammarFloat/security/advisories) tab of this repository
2. Click **"Report a vulnerability"**
3. Fill in the details and submit privately

### What to Include

- Description of the vulnerability
- Steps to reproduce
- Potential impact
- Suggested fix (if any)

### Response Timeline

- **Acknowledgment:** Within 72 hours
- **Initial Assessment:** Within 7 days
- **Fix Development:** Varies by severity
- **Coordinated Disclosure:** After a patch is released

## Scope

This policy covers:
- The Android application code (`app/`)
- Build configuration (`build.gradle.kts`, `gradle/`)
- Any backend infrastructure (currently none — app communicates directly with AI providers)

## Out of Scope

- Vulnerabilities in third-party AI provider APIs (Anthropic, OpenAI, Gemini)
- Android OS vulnerabilities
- Device manufacturer modifications

## Security Best Practices for Users

- Keep the app updated to the latest version
- Only download APKs from the official GitHub Releases page
- Review the permissions requested by the app
- Use strong, unique API keys for AI providers
- Disable the accessibility service when not needed