# One entry for source upload, main release and official module release.
# Commit reviewed code, version numbers and notes, then run:
#   .\scripts\release.ps1 -Version 1.2.17
# Retry with the original APK:
#   .\scripts\release.ps1 -Version 1.2.17 -Apk .\dist\HonorDuoX-1.2.17.apk
# -DryRun checks locally. -VerifyOnly checks existing public releases without writing.
[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)][string]$Version,
    [string]$NotesFile,
    [string]$Notes,
    [string]$Apk,
    [switch]$DryRun,
    [switch]$VerifyOnly,
    [switch]$OnlyModule,
    [switch]$SkipModuleDocs
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Release.Common.ps1')
$releaseRoot = Split-Path $PSScriptRoot -Parent
$config = Get-ReleaseConfig $releaseRoot
$stamp = Get-ReleaseVersion $Version
if ($DryRun -and $VerifyOnly) { throw 'Choose either -DryRun or -VerifyOnly.' }
if ([string]::IsNullOrWhiteSpace($Notes)) {
    if (-not $NotesFile) { $NotesFile = Join-Path $releaseRoot "docs/release-notes/release-notes-$Version.md" }
    if (-not (Test-Path -LiteralPath $NotesFile)) { throw "Release notes not found: $NotesFile" }
    $Notes = [IO.File]::ReadAllText((Resolve-Path -LiteralPath $NotesFile).Path, [Text.Encoding]::UTF8)
}
if ([string]::IsNullOrWhiteSpace($Notes)) { throw 'Release notes cannot be empty.' }
if (($OnlyModule -or $VerifyOnly) -and -not $Apk) { throw 'Pass the original release APK with -Apk.' }
$commit = $null
if (-not $DryRun -and -not $VerifyOnly -and -not $OnlyModule) {
    $commit = Assert-ReleaseSource $releaseRoot $stamp $config
}
$toolchain = $null
try {
    $toolchain = Initialize-ReleaseEnvironment $releaseRoot
    $dist = Join-Path $releaseRoot 'dist'
    $assetPath = Join-Path $dist "$($config.appName)-$Version.apk"
    $manifestPath = Join-Path $dist "$($config.appName)-$Version.release.json"
    if (-not $Apk -and $commit -and (Test-Path -LiteralPath $manifestPath) -and (Test-Path -LiteralPath $assetPath)) {
        $manifest = Get-Content -LiteralPath $manifestPath -Raw -Encoding UTF8 | ConvertFrom-Json
        $hash = (Get-FileHash -LiteralPath $assetPath -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($manifest.commit -eq $commit -and $manifest.sha256 -eq $hash -and $manifest.version -eq $Version) {
            $Apk = $assetPath
            Write-Host 'Reusing the verified APK from this commit.'
        }
    }
    if (-not $Apk) {
        $wrapper = Join-Path $releaseRoot 'gradlew.bat'
        $arguments = @('--project-dir',$releaseRoot,':app:assembleRelease',':app:testDebugUnitTest',
            '--console=plain',"-PversionName=$Version","-PversionCode=$($stamp.Code)","-Prepo=$($config.sourceRepository)")
        $build = Invoke-ReleaseNative $wrapper $arguments
        $build.Output -split [char]10 | Where-Object { $_ -match '^BUILD |^FAILURE|error:' } | ForEach-Object { Write-Host $_ }
        $Apk = Join-Path $releaseRoot 'app/build/outputs/apk/release/app-release.apk'
    }
    $artifact = Get-ReleaseApk $Apk $stamp $config $toolchain
    Write-Host "$($config.appName) $Version ($($stamp.Code)), $($artifact.Size) bytes"
    Write-Host "SHA-256: $($artifact.Sha256)"
    if ($DryRun) {
        Write-Host "DRY RUN: $($config.sourceRepository) / $($stamp.SourceTag)"
        Write-Host "DRY RUN: $($config.moduleRepository) / $($stamp.ModuleTag)"
        Write-Host 'Package, version and signature verified. No credentials, pushes or cloud writes were used.'
        return
    }
    $headers = Get-ReleaseHeaders $releaseRoot
    $moduleInfo = Invoke-ReleaseApi -Uri "https://api.github.com/repos/$($config.moduleRepository)" -Headers $headers
    if ([string]::IsNullOrWhiteSpace($moduleInfo.description)) {
        throw 'The official module repository description is empty; set the module name in its GitHub About panel.'
    }
    $sourceTitle = "$($config.appName) $Version"
    if ($VerifyOnly) {
        $source = Test-PublishedRelease $config.sourceRepository $stamp.SourceTag $sourceTitle $Notes $artifact $headers
        $module = Test-PublishedRelease $config.moduleRepository $stamp.ModuleTag $Version $Notes $artifact $headers
    } else {
        New-Item -ItemType Directory -Force -Path $dist | Out-Null
        if ($artifact.Path -ne [IO.Path]::GetFullPath($assetPath)) {
            if (Test-Path -LiteralPath $assetPath) {
                $existingHash = (Get-FileHash -LiteralPath $assetPath -Algorithm SHA256).Hash.ToLowerInvariant()
                if ($existingHash -ne $artifact.Sha256) { throw 'The version-named APK already contains different bytes. Keep the original and use a new version.' }
            } else { Copy-Item -LiteralPath $artifact.Path -Destination $assetPath }
            $artifact = Get-ReleaseApk $assetPath $stamp $config $toolchain
        }
        if (-not $OnlyModule) {
            @{version=$Version; versionCode=$stamp.Code; commit=$commit; sha256=$artifact.Sha256; bytes=$artifact.Size} |
                ConvertTo-Json | Set-Content -LiteralPath $manifestPath -Encoding UTF8
            Push-ReleaseSource $releaseRoot $stamp $config $commit
            $source = Publish-ReleaseRepository $config.sourceRepository $stamp.SourceTag $sourceTitle $Notes $commit $artifact $headers
        } else {
            $source = Test-PublishedRelease $config.sourceRepository $stamp.SourceTag $sourceTitle $Notes $artifact $headers
            Invoke-ReleaseNative git @('-C',$releaseRoot,'fetch','origin',"refs/tags/$($stamp.SourceTag):refs/tags/$($stamp.SourceTag)") | Out-Null
        }
        if (-not $SkipModuleDocs) { Sync-ReleaseModuleDocs $releaseRoot $stamp $config }
        $module = Publish-ReleaseRepository $config.moduleRepository $stamp.ModuleTag $Version $Notes $config.branch $artifact $headers
    }
    if ($source.Sha256 -ne $module.Sha256) { throw 'The two release APKs differ.' }
    # Show the published Markdown without mixing it into the JSON result stream.
    if (-not $VerifyOnly) { Write-Host $Notes }
    [pscustomobject]@{
        Version=$Version; VersionCode=$stamp.Code; Main=$source.Url; OfficialModule=$module.Url
        MainDownload=$source.Download; ModuleDownload=$module.Download
        Bytes=$artifact.Size; Sha256=$artifact.Sha256; SameApkVerified=$true
        ReadOnly=[bool]$VerifyOnly
    } | ConvertTo-Json -Depth 4
} finally {
    if ($toolchain) { Restore-ReleaseEnvironment $toolchain.Saved }
}
