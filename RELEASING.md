# Releasing GrammarFloat

There are two ways to produce a release APK:

| Method | Command | When to use |
|---|---|---|
| Local | `.\release.ps1` | You want a signed APK on your machine now |
| CI | push a `v<version>--release` tag | You want a GitHub Release with the APK attached |

Both use the same version encoding and the same signing key, so a local `2.5.8` and a CI `v2.5.8` produce the same `versionCode`.

## Local release build

`release.ps1` is a Windows PowerShell script at the repository root. Run it from the repo directory.

### Usage

```powershell
.\release.ps1                 # bump patch: 2.5.7 -> 2.5.8, build, verify
.\release.ps1 -Bump minor     # bump minor: 2.5.7 -> 2.6.0
.\release.ps1 -Bump major     # bump major: 2.5.7 -> 3.0.0
.\release.ps1 -Version 3.0.0  # set an explicit version, no increment
.\release.ps1 -DryRun         # show the plan; no files changed, no build
.\release.ps1 -Tag            # after success, create local git tag v<version>
```

Flags can be combined, for example:

```powershell
.\release.ps1 -Bump minor -Tag -DryRun
```

If PowerShell refuses to run the script, use:

```powershell
pwsh -ExecutionPolicy Bypass -File .\release.ps1
```

### Parameters

| Parameter | Values | Default | Meaning |
|---|---|---|---|
| `-Bump` | `patch`, `minor`, `major` | `patch` | Which version component to increment. Mutually exclusive with `-Version`. |
| `-Version` | `MAJOR.MINOR[.PATCH]`, optional `v` prefix | — | Use this exact version instead of incrementing. |
| `-DryRun` | switch | off | Print the planned version and pre-flight checks only. |
| `-Tag` | switch | off | Create the local tag `v<version>` after a successful build. It is **not pushed**. |

### Prerequisites

`local.properties` (git-ignored) must contain the signing configuration that `app/build.gradle.kts` reads:

```properties
sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk
RELEASE_STORE_FILE=C\:/path/to/your-upload-keystore
RELEASE_STORE_PASSWORD=...
RELEASE_KEY_ALIAS=...
RELEASE_KEY_PASSWORD=...
```

The script checks all of these **before** building. Gradle would otherwise silently produce an *unsigned* release APK when no keystore is configured.

Use the same keystore that the CI secret `RELEASE_KEYSTORE_BASE64` holds. Re-signing an update with a different key prevents users from upgrading.

### What the script does

1. Reads the current version from the fallback values in `app/build.gradle.kts`.
2. Computes the next version and `versionCode`.
3. Checks signing configuration and that the keystore file exists. If `v<version>` or `v<version>--release` already exists, prints a warning.
4. Writes the new values into `app/build.gradle.kts`.
5. Removes old APKs from `app/build/outputs/apk/release/` and runs `assembleRelease`.
6. Verifies the APK with `apksigner` (from the newest SDK build-tools).
7. Prints the APK path, size and SHA-256.
8. On failure, restores `app/build.gradle.kts` to its previous content.

### Example output

```
  GrammarFloat local release
  --------------------------
  current version : 2.5.7 (versionCode 2)
  new version     : 2.5.8 (versionCode 2005008)
  keystore        : C:\Users\arunj\keys\grammarfloat-upload
  bump type       : patch

==> Writing version 2.5.8 (versionCode 2005008) to app/build.gradle.kts
==> Building signed release APK
==> Verifying the APK signature
    signature OK

  Release build finished
  ----------------------
  version    : 2.5.8 (versionCode 2005008)
  apk        : D:\Projects\GrammarAI\app\build\outputs\apk\release\grammar_float-2.5.8-release.apk
  size       : 2.37 MB
  sha256     : 7553B739EF80E1A5F8D0BE8BA4B14C1A07F150C2611ABEF20A1465223979A230

Version bumped in app/build.gradle.kts. Commit it:
    git commit -am "Bump version to 2.5.8"
```

The bumped version stays in the working tree on success — commit it so the source matches the APK you shipped.

### Output location

APKs are named by `versionName` via `base.archivesName` in `app/build.gradle.kts`:

```
app/build/outputs/apk/release/grammar_float-<versionName>-release.apk
```

Install one locally with:

```powershell
adb install -r .\app\build\outputs\apk\release\grammar_float-2.5.8-release.apk
```

## Version numbering

Both the script and the CI workflow encode `versionCode` as:

```
major * 1000000 + minor * 1000 + patch
```

| Version | versionCode |
|---|---|
| 2.5.7 | 2005007 |
| 2.5.8 | 2005008 |
| 2.6.0 | 2006000 |
| 3.0.0 | 3000000 |

The patch component must be in the range 0–999, and the resulting code must stay below Android's maximum of 2100000000; both the script and the workflow reject values outside those limits. The fallback values in `app/build.gradle.kts` reflect the last local release and are only used by IDE builds — `release.ps1` and CI always pass explicit `-PversionName` / `-PversionCode` values.

## Publishing through GitHub Actions

The [`Release`](.github/workflows/release.yml) workflow triggers on any pushed tag matching `*--release*`:

```bash
git tag v2.6.0--release
git push origin v2.6.0--release
```

It derives `versionName` by stripping `--release` and the leading `v`, computes `versionCode` with the formula above, and then:

1. Restores the keystore and **validates it with `keytool` before building**, so a bad secret fails in seconds rather than after a full build.
2. Builds the signed release APK with Gradle.
3. Verifies the APK with `apksigner` and checks the packaged `versionName` / `versionCode` against the tag - an unsigned APK or a build that ignored the version overrides fails the job instead of being published.
4. Reads the release body from the matching `## <version>` section in [`CHANGELOG.md`](CHANGELOG.md). If there is no such section, it falls back to GitHub's auto-generated notes.
5. Uploads the APK and its `.apk.sha256` checksum as a workflow artifact and as GitHub Release assets.
6. Writes a job summary with the version, size and SHA-256.
7. **Cleans up on every outcome** (`if: always()`): stops Gradle daemons and removes the decoded keystore, `local.properties` and `app/build` from the runner.

Re-running on an existing tag replaces the assets instead of failing, and refreshes the release body from `CHANGELOG.md` when that version's section exists. The workflow caches Gradle dependencies, the wrapper, and the auto-provisioned JDKs to keep runs fast.

### Release notes

Write user-facing notes in [`CHANGELOG.md`](CHANGELOG.md) before tagging. The workflow looks for a level-two heading whose text matches the version from the tag:

```markdown
## 2.6.0

### Added
- Voice input for the floating bubble

### Fixed
- Crash when the API key is missing
```

For tag `v2.6.0--release` the `## 2.6.0` section becomes the GitHub Release body. The heading itself is not published, only the content below it. Accepted heading forms are `## 2.6.0`, `## [2.6.0] - 2026-12-01`, and `## v2.6.0`. `## Unreleased` and all other sections are ignored by a release, so gather entries there, then move them into a versioned section when you are ready to ship.

### Required repository secrets

| Secret | Value |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | Base64 of the upload keystore (`base64 -w0 upload.jks`) |
| `RELEASE_STORE_PASSWORD` | Keystore password |
| `RELEASE_KEY_ALIAS` | Key alias inside the keystore |
| `RELEASE_KEY_PASSWORD` | Key password |

`GITHUB_TOKEN` is provided automatically. Signing passwords must not contain backslashes: `local.properties` is parsed as Java `Properties`, where `\` is an escape character.

## Building manually

To build without the script, pass the version explicitly. The APK will only be signed if `local.properties` contains the four `RELEASE_*` keys.

```bash
./gradlew assembleRelease -PversionName=2.6.0 -PversionCode=2006000
```

## Troubleshooting

| Problem | Cause / fix |
|---|---|
| `local.properties is missing: ...` | Add the four `RELEASE_*` keys listed above. |
| `Keystore not found: ...` | `RELEASE_STORE_FILE` is relative to `app/` unless absolute; check the path and that `\:` separators are present. |
| `apksigner rejected ...` | The keystore/alias/passwords do not match; the APK is not signed correctly. |
| `apksigner not found ...` | No build-tools installed, or `sdk.dir` is wrong. Install build-tools via the Android SDK manager. |
| `Build failed; app/build.gradle.kts was restored` | Expected rollback. Fix the build error and run the script again; no version was consumed. |
| `Tag(s) already exist for this version` | The version was already released. Use `-Bump minor` or `-Version` to pick a new one. |
| Release body shows auto-generated notes | Add a non-empty `## <version>` section to `CHANGELOG.md` whose heading matches the tag version (the tag with `--release` and the leading `v` removed). |
| Compose/AAR metadata failure | `compileSdkMinor = 1` must remain in `app/build.gradle.kts` and the `platforms;android-37.1` SDK package must be installed. Do not disable `checkReleaseAarMetadata`. |
