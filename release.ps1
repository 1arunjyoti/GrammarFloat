<#
.SYNOPSIS
    Builds a signed release APK locally with an automatically incremented version.

.DESCRIPTION
    Bumps the versionName/versionCode fallbacks in app/build.gradle.kts, builds a
    signed release APK, verifies the signature and prints everything you need.

    versionCode uses the same encoding as the GitHub release workflow:
        major * 1000000 + minor * 1000 + patch
    so a locally built 2.5.8 and a CI built v2.5.8 get the same versionCode.

    The bump is written to app/build.gradle.kts and kept on success. If the build
    fails, the file is restored so you do not end up with a version nobody shipped.

.PARAMETER Bump
    Which version component to increment. Defaults to patch.
    patch: 2.5.7 -> 2.5.8 | minor: 2.5.7 -> 2.6.0 | major: 2.5.7 -> 3.0.0

.PARAMETER Version
    Use an explicit version instead of incrementing, e.g. -Version 3.0.0.

.PARAMETER DryRun
    Show what would be built without modifying files or running Gradle.

.PARAMETER Tag
    Create the local git tag v<version> after a successful build (not pushed).

.EXAMPLE
    .\release.ps1

.EXAMPLE
    .\release.ps1 -Bump minor

.EXAMPLE
    .\release.ps1 -Version 3.0.0 -Tag

.EXAMPLE
    .\release.ps1 -DryRun
#>
[CmdletBinding(DefaultParameterSetName = 'Bump')]
param(
    [Parameter(ParameterSetName = 'Bump')]
    [ValidateSet('patch', 'minor', 'major')]
    [string] $Bump = 'patch',

    [Parameter(ParameterSetName = 'Explicit', Mandatory = $true)]
    [string] $Version,

    [switch] $Tag,

    [switch] $DryRun
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$RepoRoot   = $PSScriptRoot
$BuildFile  = Join-Path $RepoRoot 'app\build.gradle.kts'
$Gradlew    = Join-Path $RepoRoot 'gradlew.bat'
$ApkDir     = Join-Path $RepoRoot 'app\build\outputs\apk\release'
$LocalProps = Join-Path $RepoRoot 'local.properties'

# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------

function Write-Step {
    param([string] $Message)
    Write-Host "==> $Message" -ForegroundColor Cyan
}

function Read-PropertiesFile {
    <#
        Minimal Java .properties reader: enough for sdk.dir and RELEASE_* keys.
        Handles comments, '=' separators and backslash escapes (\\ \: \= \ ).
    #>
    param([string] $Path)

    $values = @{}
    if (-not (Test-Path -LiteralPath $Path)) { return $values }

    foreach ($line in [System.IO.File]::ReadAllLines($Path)) {
        $trimmed = $line.Trim()
        if ($trimmed -eq '' -or $trimmed.StartsWith('#') -or $trimmed.StartsWith('!')) { continue }

        $idx = $trimmed.IndexOf('=')
        if ($idx -lt 1) { continue }

        $key = $trimmed.Substring(0, $idx).Trim()
        $value = [regex]::Replace($trimmed.Substring($idx + 1).Trim(), '\\([:=\\ ])', '$1')
        $values[$key] = $value
    }
    return $values
}

function Get-CurrentVersion {
    param([string] $Path)

    $text = [System.IO.File]::ReadAllText($Path)
    $nameMatch = [regex]::Match($text, '(?m)^[ \t]*versionName[ \t]*=[^\r\n]*?\?:[ \t]*"([^"]+)"')
    $codeMatch = [regex]::Match($text, '(?m)^[ \t]*versionCode[ \t]*=[^\r\n]*?\?:[ \t]*(\d+)')

    if (-not $nameMatch.Success -or -not $codeMatch.Success) {
        throw "Could not read the versionName/versionCode fallbacks from '$Path'. Expected lines such as: versionName = ... ?: `"1.0.0`""
    }

    [pscustomobject]@{
        Name = $nameMatch.Groups[1].Value
        Code = [int] $codeMatch.Groups[1].Value
    }
}

function New-VersionObject {
    param([int] $Major, [int] $Minor, [int] $Patch)

    [pscustomobject]@{
        Major = $Major
        Minor = $Minor
        Patch = $Patch
        Text  = "$Major.$Minor.$Patch"
    }
}

function ConvertTo-Version {
    param([string] $Text)

    $value = $Text.Trim()
    if ($value.StartsWith('v') -or $value.StartsWith('V')) { $value = $value.Substring(1) }

    if ($value -notmatch '^(\d+)\.(\d+)(?:\.(\d+))?$') {
        throw "Invalid version '$Text'. Expected MAJOR.MINOR or MAJOR.MINOR.PATCH, for example 2.6.0."
    }

    $major = [int] $Matches[1]
    $minor = [int] $Matches[2]
    $patch = if ($Matches[3]) { [int] $Matches[3] } else { 0 }

    New-VersionObject -Major $major -Minor $minor -Patch $patch
}

function Get-NextVersion {
    param($Current, [string] $Part)

    switch ($Part) {
        'major' { New-VersionObject -Major ($Current.Major + 1) -Minor 0 -Patch 0 }
        'minor' { New-VersionObject -Major $Current.Major -Minor ($Current.Minor + 1) -Patch 0 }
        default { New-VersionObject -Major $Current.Major -Minor $Current.Minor -Patch ($Current.Patch + 1) }
    }
}

function Get-VersionCode {
    param($Version)

    if ($Version.Patch -ge 1000) {
        throw "Patch component $($Version.Patch) does not fit the versionCode encoding (0-999). Use -Version with a smaller patch, or bump minor."
    }

    $code = ($Version.Major * 1000000) + ($Version.Minor * 1000) + $Version.Patch
    if ($code -gt 2100000000) {
        throw "Computed versionCode $code exceeds Android's maximum of 2100000000."
    }
    return $code
}

function Set-VersionInBuildFile {
    param([string] $Path, [string] $VersionName, [int] $VersionCode)

    $text = [System.IO.File]::ReadAllText($Path)

    $namePattern = '(?m)^(?<pre>[ \t]*versionName[ \t]*=[^\r\n]*?\?:[ \t]*")[^"\r\n]*(?<post>")'
    $codePattern = '(?m)^(?<pre>[ \t]*versionCode[ \t]*=[^\r\n]*?\?:[ \t]*)(?<val>\d+)'

    $text = [regex]::Replace($text, $namePattern, ('${pre}' + $VersionName + '${post}'))
    $text = [regex]::Replace($text, $codePattern, ('${pre}' + $VersionCode))

    [System.IO.File]::WriteAllText($Path, $text, (New-Object System.Text.UTF8Encoding($false)))
}

function Find-ApkSigner {
    param([hashtable] $Properties)

    $sdkDir = $Properties['sdk.dir']
    if (-not $sdkDir) { $sdkDir = $env:ANDROID_HOME }
    if (-not $sdkDir) { $sdkDir = $env:ANDROID_SDK_ROOT }
    if (-not $sdkDir) { return $null }

    $buildTools = Join-Path $sdkDir 'build-tools'
    if (-not (Test-Path -LiteralPath $buildTools)) { return $null }

    Get-ChildItem -LiteralPath $buildTools -Directory |
        Sort-Object Name -Descending |
        ForEach-Object { Join-Path $_.FullName 'apksigner.bat' } |
        Where-Object { Test-Path -LiteralPath $_ } |
        Select-Object -First 1
}

# ---------------------------------------------------------------------------
# Resolve the target version
# ---------------------------------------------------------------------------

if (-not (Test-Path -LiteralPath $BuildFile)) {
    throw "Missing '$BuildFile'. Run this script from the repository checkout."
}
if (-not (Test-Path -LiteralPath $Gradlew)) {
    throw "Missing '$Gradlew'."
}

$current = Get-CurrentVersion -Path $BuildFile

if ($PSCmdlet.ParameterSetName -eq 'Explicit') {
    $next = ConvertTo-Version -Text $Version
} else {
    $next = Get-NextVersion -Current (ConvertTo-Version -Text $current.Name) -Part $Bump
}

$newName = $next.Text
$newCode = Get-VersionCode -Version $next

if ($newCode -le $current.Code) {
    Write-Warning "New versionCode $newCode is not greater than the current one ($($current.Code)). Android devices reject installs that go backwards."
}

# ---------------------------------------------------------------------------
# Pre-flight: signing must be configured, otherwise Gradle silently produces
# an UNSIGNED release APK.
# ---------------------------------------------------------------------------

$properties = Read-PropertiesFile -Path $LocalProps

$missing = @()
if (-not $properties['RELEASE_STORE_FILE']) { $missing += 'RELEASE_STORE_FILE' }
if (-not $properties['RELEASE_STORE_PASSWORD']) { $missing += 'RELEASE_STORE_PASSWORD' }
if (-not $properties['RELEASE_KEY_ALIAS']) { $missing += 'RELEASE_KEY_ALIAS' }
if (-not $properties['RELEASE_KEY_PASSWORD']) { $missing += 'RELEASE_KEY_PASSWORD' }

if ($missing.Count -gt 0) {
    throw "local.properties is missing: $($missing -join ', '). Add them (see the Releasing section of README.md) or the release APK will not be signed."
}

$storeFile = $properties['RELEASE_STORE_FILE']
if (-not [System.IO.Path]::IsPathRooted($storeFile)) {
    $storeFile = Join-Path (Join-Path $RepoRoot 'app') $storeFile
}
$storeFile = [System.IO.Path]::GetFullPath($storeFile)
if (-not (Test-Path -LiteralPath $storeFile)) {
    throw "Keystore not found: '$storeFile' (from RELEASE_STORE_FILE in local.properties)."
}

# ---------------------------------------------------------------------------
# Report / dry run
# ---------------------------------------------------------------------------

Write-Host ''
Write-Host '  GrammarFloat local release' -ForegroundColor White
Write-Host '  --------------------------'
Write-Host "  current version : $($current.Name) (versionCode $($current.Code))"
Write-Host "  new version     : $newName (versionCode $newCode)" -ForegroundColor Green
Write-Host "  keystore        : $storeFile"
Write-Host "  bump type       : $(if ($PSCmdlet.ParameterSetName -eq 'Explicit') { 'explicit' } else { $Bump })"
Write-Host ''

try {
    $existingTags = @(& git tag --list "v$newName" "v$newName--release" 2>$null)
} catch {
    $existingTags = @()
}
if ($existingTags.Count -gt 0) {
    Write-Warning "Tag(s) already exist for this version: $($existingTags -join ', '). Rebuilding a version that was already released."
}

if ($DryRun) {
    Write-Host 'Dry run: no files changed, Gradle not started.' -ForegroundColor Yellow
    return
}

# ---------------------------------------------------------------------------
# Bump, build, verify - restore the file if anything fails
# ---------------------------------------------------------------------------

$originalContent = [System.IO.File]::ReadAllText($BuildFile)
$built = $false

try {
    Write-Step "Writing version $newName (versionCode $newCode) to app/build.gradle.kts"
    Set-VersionInBuildFile -Path $BuildFile -VersionName $newName -VersionCode $newCode

    if (Test-Path -LiteralPath $ApkDir) {
        Get-ChildItem -LiteralPath $ApkDir -Filter '*.apk' | Remove-Item -Force
    }

    Write-Step 'Building signed release APK'
    Push-Location $RepoRoot
    try {
        & $Gradlew --no-daemon assembleRelease "-PversionName=$newName" "-PversionCode=$newCode"
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle failed with exit code $LASTEXITCODE."
        }
    } finally {
        Pop-Location
    }

    $apk = Get-ChildItem -LiteralPath $ApkDir -Filter '*.apk' -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending |
        Select-Object -First 1
    if (-not $apk) {
        throw "No APK was produced in '$ApkDir'."
    }

    Write-Step 'Verifying the APK signature'
    $apksigner = Find-ApkSigner -Properties $properties
    if ($apksigner) {
        & $apksigner verify --print-certs $apk.FullName | Out-Null
        if ($LASTEXITCODE -ne 0) {
            throw "apksigner rejected '$($apk.Name)'. The APK is not correctly signed."
        }
        Write-Host '    signature OK' -ForegroundColor Green
    } else {
        Write-Warning 'apksigner not found under the SDK build-tools; skipped signature verification.'
    }

    $built = $true

    $hash = (Get-FileHash -LiteralPath $apk.FullName -Algorithm SHA256).Hash
    $sizeMb = [math]::Round($apk.Length / 1MB, 2)

    Write-Host ''
    Write-Host '  Release build finished' -ForegroundColor Green
    Write-Host '  ----------------------'
    Write-Host "  version    : $newName (versionCode $newCode)"
    Write-Host "  apk        : $($apk.FullName)"
    Write-Host "  size       : $sizeMb MB"
    Write-Host "  sha256     : $hash"
    Write-Host ''

    if ($Tag) {
        Write-Step "Creating git tag v$newName"
        & git tag "v$newName"
        if ($LASTEXITCODE -ne 0) {
            throw "git tag v$newName failed."
        }
        Write-Host "    tagged v$newName (not pushed)" -ForegroundColor Green
    }

    Write-Host "Version bumped in app/build.gradle.kts. Commit it:" -ForegroundColor Yellow
    Write-Host "    git commit -am `"Bump version to $newName`""
    Write-Host ''
} catch {
    if (-not $built) {
        [System.IO.File]::WriteAllText($BuildFile, $originalContent, (New-Object System.Text.UTF8Encoding($false)))
        Write-Warning 'Build failed; app/build.gradle.kts was restored to its previous version.'
    }
    throw
}
