# Compatibility entry for backfilling the official module repository.
[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)][string]$Version,
    [int]$VersionCode,
    [Parameter(Mandatory=$true)][string]$Apk,
    [string]$NotesFile,
    [string]$Notes,
    [string]$TagName,
    [string]$Title,
    [switch]$DryRun,
    [switch]$VerifyOnly,
    [switch]$KeepOldReleases,
    [switch]$SkipReadme,
    [switch]$Force
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Release.Common.ps1')
$stamp = Get-ReleaseVersion $Version
if ($VersionCode -and $VersionCode -ne $stamp.Code) { throw 'VersionCode does not match Version.' }
if ($TagName -and $TagName -ne $stamp.ModuleTag) { throw 'Official module tag must be versionCode-versionName.' }
if ($Title -and $Title -ne $Version) { throw 'Official module release title must be the version name.' }
if ($Force) { throw 'Replacing a published APK is disabled. Publish a new patch version.' }
$parameters = @{Version=$Version; Apk=$Apk; OnlyModule=$true}
if ($NotesFile) { $parameters.NotesFile=$NotesFile }
if ($Notes) { $parameters.Notes=$Notes }
if ($DryRun) { $parameters.DryRun=$true }
if ($VerifyOnly) { $parameters.VerifyOnly=$true }
if ($SkipReadme) { $parameters.SkipModuleDocs=$true }
# History is always retained; KeepOldReleases remains accepted for older callers.
& (Join-Path $PSScriptRoot 'release.ps1') @parameters
