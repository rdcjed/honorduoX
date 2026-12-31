# Shared release implementation. No cloud operations run when this file is loaded.
Set-StrictMode -Version 2.0

function Invoke-ReleaseNative {
    param([string]$Exe, [string[]]$NativeArguments, [switch]$AllowFailure)
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & $Exe @NativeArguments 2>&1
        $code = $LASTEXITCODE
    } finally { $ErrorActionPreference = $previous }
    $text = (@($output | ForEach-Object { "$_" }) -join [char]10).Trim()
    if ($code -ne 0 -and -not $AllowFailure) { throw "$Exe failed ($code): $text" }
    [pscustomobject]@{ Output = $text; ExitCode = $code }
}

function Get-ReleaseVersion {
    param([string]$Version)
    if ($Version -notmatch '^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$') {
        throw 'Version must use major.minor.patch, for example 1.2.17.'
    }
    $parts = @($Version.Split('.') | ForEach-Object { [long]$_ })
    $code = $parts[0] * 10000 + $parts[1] * 100 + $parts[2]
    if ($parts[1] -gt 99 -or $parts[2] -gt 99 -or $code -lt 1 -or $code -gt 2100000000) {
        throw 'Version components would produce an invalid or ambiguous Android versionCode.'
    }
    [pscustomobject]@{
        Name = $Version; Code = [int]$code
        SourceTag = "v$Version"; ModuleTag = "$code-$Version"
    }
}

function Get-ReleaseConfig {
    param([string]$Root)
    $config = Get-Content -LiteralPath (Join-Path $Root 'scripts/release.config.json') -Raw -Encoding UTF8 |
        ConvertFrom-Json
    if ($config.appName -notmatch '^[A-Za-z][A-Za-z0-9._-]*$' -or
        $config.sourceRepository -notmatch '^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$' -or
        $config.moduleRepository -notmatch '^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$') {
        throw 'Invalid repository or artifact name in release.config.json.'
    }
    if ($config.moduleRepository -ne ('Xposed-Modules-Repo/' + $config.packageName)) {
        throw 'The official module repository must match the application package.'
    }
    if ($config.certificateSha256 -notmatch '^[a-f0-9]{64}$') { throw 'Invalid signing certificate fingerprint.' }
    $origin = (Invoke-ReleaseNative git @('-C', $Root, 'remote', 'get-url', 'origin')).Output
    $slug = ($origin -replace '^.*github\.com[:/]', '') -replace '\.git/?$', ''
    if ($slug -ne $config.sourceRepository) { throw 'origin does not match release.config.json.' }
    return $config
}

function Initialize-ReleaseEnvironment {
    param([string]$Root)
    $keys = @('JAVA_HOME','ANDROID_HOME','GRADLE_USER_HOME','ANDROID_USER_HOME','JAVA_TOOL_OPTIONS')
    $saved = @{}
    foreach ($key in $keys) { $saved[$key] = [Environment]::GetEnvironmentVariable($key, 'Process') }
    try {
        $parent = Split-Path $Root -Parent
        if (-not $parent) { $parent = $Root }
        $tools = Join-Path $parent '.tools/honor-android'
        if (-not $env:JAVA_HOME) {
            $jdk = Get-ChildItem -LiteralPath (Join-Path $tools 'java') -Directory -ErrorAction SilentlyContinue |
                Where-Object Name -Like 'jdk-21*' | Select-Object -First 1
            if ($jdk) { $env:JAVA_HOME = $jdk.FullName }
        }
        $java = Join-Path $env:JAVA_HOME 'bin/java.exe'
        if (-not (Test-Path -LiteralPath $java)) { throw 'Set JAVA_HOME to a JDK 21 installation.' }
        $javaVersion = (Invoke-ReleaseNative $java @('-version')).Output
        if ($javaVersion -notmatch 'version "21[.+"]') { throw 'The project requires JDK 21.' }
        if (-not $env:ANDROID_HOME) { $env:ANDROID_HOME = $env:ANDROID_SDK_ROOT }
        if (-not $env:ANDROID_HOME -and (Test-Path -LiteralPath (Join-Path $Root 'local.properties'))) {
            $line = Get-Content -LiteralPath (Join-Path $Root 'local.properties') |
                Where-Object { $_ -match '^\s*sdk\.dir\s*=' } | Select-Object -First 1
            if ($line) {
                $env:ANDROID_HOME = (($line -replace '^\s*sdk\.dir\s*=', '').Trim() -replace '\\\\','\') -replace '\\:',':'
            }
        }
        if (-not $env:ANDROID_HOME -and (Test-Path -LiteralPath (Join-Path $tools 'sdk'))) {
            $env:ANDROID_HOME = Join-Path $tools 'sdk'
        }
        if (-not $env:ANDROID_HOME) { throw 'Set ANDROID_HOME or sdk.dir in local.properties.' }
        foreach ($entry in @(@('GRADLE_USER_HOME','gradle-user'),@('ANDROID_USER_HOME','android-user'))) {
            if (-not [Environment]::GetEnvironmentVariable($entry[0], 'Process')) {
                $path = Join-Path $tools $entry[1]
                if (Test-Path -LiteralPath $path) { [Environment]::SetEnvironmentVariable($entry[0], $path, 'Process') }
            }
        }
        $javaUser = Join-Path $tools 'java-user'
        if (-not $env:JAVA_TOOL_OPTIONS -and (Test-Path -LiteralPath $javaUser)) {
            $env:JAVA_TOOL_OPTIONS = '-Duser.home="' + $javaUser + '"'
        }
        $buildTools = Get-ChildItem -LiteralPath (Join-Path $env:ANDROID_HOME 'build-tools') -Directory |
            Where-Object { $_.Name -match '^\d+\.\d+\.\d+$' } |
            Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
        if (-not $buildTools) { throw 'Android SDK build-tools were not found.' }
        [pscustomobject]@{
            Saved = $saved; Java = $java
            Aapt = Join-Path $buildTools.FullName 'aapt2.exe'
            Signer = Join-Path $buildTools.FullName 'lib/apksigner.jar'
        }
    } catch {
        Restore-ReleaseEnvironment $saved
        throw
    }
}

function Restore-ReleaseEnvironment {
    param([hashtable]$Saved)
    foreach ($key in $Saved.Keys) { [Environment]::SetEnvironmentVariable($key, $Saved[$key], 'Process') }
}

function Get-ReleaseApk {
    param([string]$Apk, $Version, $Config, $Toolchain)
    $path = (Resolve-Path -LiteralPath $Apk).Path
    $badging = (Invoke-ReleaseNative $Toolchain.Aapt @('dump','badging',$path)).Output
    $packageLine = $badging -split [char]10 | Where-Object { $_ -match '^package:' } | Select-Object -First 1
    if (-not $packageLine) { throw 'APK package metadata was not found.' }
    foreach ($expected in @("name='$($Config.packageName)'", "versionName='$($Version.Name)'", "versionCode='$($Version.Code)'")) {
        if (-not $packageLine.Contains($expected)) { throw "APK metadata mismatch: expected $expected" }
    }
    $cert = (Invoke-ReleaseNative $Toolchain.Java @('-jar',$Toolchain.Signer,'verify','--print-certs',$path)).Output
    if ($cert -notmatch ('certificate SHA-256 digest:\s*' + [regex]::Escape($Config.certificateSha256))) {
        throw 'APK signing certificate does not match the existing application.'
    }
    [pscustomobject]@{
        Path = $path; Name = "$($Config.appName)-$($Version.Name).apk"
        Size = (Get-Item -LiteralPath $path).Length
        Sha256 = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant()
    }
}

function Get-ReleaseHeaders {
    param([string]$Root)
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $inputLines = @('protocol=https','host=github.com','','') -join [char]10
        $credential = $inputLines | & git -C $Root credential fill 2>$null
        $code = $LASTEXITCODE
    } finally { $ErrorActionPreference = $previous }
    $line = $credential | Where-Object { $_ -like 'password=*' } | Select-Object -First 1
    if ($code -ne 0 -or -not $line) { throw 'GitHub sign-in unavailable. Sign in with Git Credential Manager first.' }
    @{ Authorization = 'Bearer ' + $line.Substring(9); Accept = 'application/vnd.github+json'; 'User-Agent' = 'HonorDuoX-release' }
}

function Get-ReleaseHttpStatus {
    param($Failure)
    try { return [int]$Failure.Exception.Response.StatusCode } catch {}
    try { return [int]$Failure.Exception.StatusCode } catch { return 0 }
}

function Test-ReleaseTransientFailure {
    param($Failure)
    $status = Get-ReleaseHttpStatus $Failure
    if ($status -gt 0) { return $status -in @(408,429,500,502,503,504) }
    return ($Failure.Exception -is [System.IO.IOException] -or
        $Failure.Exception -is [System.Net.WebException] -or
        $Failure.Exception -is [System.Net.Http.HttpRequestException])
}

function Invoke-ReleaseApi {
    param([string]$Method = 'Get', [string]$Uri, [hashtable]$Headers, $Payload, [string]$InFile)
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        try {
            $parameters = @{ Method=$Method; Uri=$Uri; Headers=$Headers; ErrorAction='Stop' }
            if ($null -ne $Payload) {
                $parameters.ContentType = 'application/json; charset=utf-8'
                $parameters.Body = [Text.Encoding]::UTF8.GetBytes(($Payload | ConvertTo-Json -Depth 12 -Compress))
            }
            if ($InFile) { $parameters.InFile=$InFile; $parameters.ContentType='application/vnd.android.package-archive' }
            return Invoke-RestMethod @parameters
        } catch {
            # POST may have succeeded before the connection broke. Its caller re-reads state before retrying.
            if ($Method -eq 'Post' -or $attempt -eq 3 -or -not (Test-ReleaseTransientFailure $_)) { throw }
            Start-Sleep -Seconds $attempt
        }
    }
}

function Get-ReleaseByTag {
    param([string]$Repository, [string]$Tag, [hashtable]$Headers)
    $api = "https://api.github.com/repos/$Repository"
    try { return Invoke-ReleaseApi -Uri "$api/releases/tags/$Tag" -Headers $Headers }
    catch { if ((Get-ReleaseHttpStatus $_) -ne 404) { throw } }
    # Draft releases may not yet be addressable by their final tag.
    for ($page = 1; ; $page++) {
        $response = Invoke-ReleaseApi -Uri "$api/releases?per_page=100&page=$page" -Headers $Headers
        $items = @($response | ForEach-Object { $_ })
        foreach ($item in $items) { if ($item.tag_name -eq $Tag) { return $item } }
        if ($items.Count -lt 100) { return $null }
    }
}

function Assert-ReleaseAsset {
    param($Asset, $Apk)
    if ($null -eq $Asset -or $Asset.state -ne 'uploaded' -or $Asset.size -ne $Apk.Size -or
        $Asset.digest -ne ('sha256:' + $Apk.Sha256)) {
        throw [InvalidOperationException]::new('APK checksum or upload state differs. Published APKs are never overwritten.')
    }
}

function Get-ReleaseAsset {
    param($Release, [string]$Name)
    @($Release.assets | Where-Object { $_.name -eq $Name }) | Select-Object -First 1
}

function Assert-ReleaseMetadata {
    param($Release, [string]$Title, [string]$Notes)
    $actual = ([string]$Release.body).Replace(([string][char]13),'').TrimEnd()
    $expected = $Notes.Replace(([string][char]13),'').TrimEnd()
    if ($Release.name -ne $Title -or $actual -ne $expected -or $Release.prerelease) {
        throw [InvalidOperationException]::new('An existing stable release has different metadata. Use a new version.')
    }
}

function Test-PublishedRelease {
    param([string]$Repository, [string]$Tag, [string]$Title, [string]$Notes, $Apk, [hashtable]$Headers)
    $release = Get-ReleaseByTag $Repository $Tag $Headers
    if ($null -eq $release -or $release.draft) { throw "No public stable release: $Repository $Tag" }
    Assert-ReleaseMetadata $release $Title $Notes
    $asset = Get-ReleaseAsset $release $Apk.Name
    Assert-ReleaseAsset $asset $Apk
    [pscustomobject]@{
        Repository=$Repository; Tag=$Tag; Url=$release.html_url
        Download=$asset.browser_download_url; Sha256=$Apk.Sha256; Bytes=$Apk.Size
    }
}

function Publish-ReleaseRepository {
    param([string]$Repository, [string]$Tag, [string]$Title, [string]$Notes,
        [string]$Target, $Apk, [hashtable]$Headers)
    $api = "https://api.github.com/repos/$Repository"
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        try {
            $release = Get-ReleaseByTag $Repository $Tag $Headers
            if ($release) {
                $asset = Get-ReleaseAsset $release $Apk.Name
                if (-not $release.draft -and $asset) {
                    Assert-ReleaseAsset $asset $Apk
                    Assert-ReleaseMetadata $release $Title $Notes
                    Write-Host "Already verified: $Repository $Tag"
                    return Test-PublishedRelease $Repository $Tag $Title $Notes $Apk $Headers
                }
            }
            $payload = @{tag_name=$Tag; name=$Title; body=$Notes; draft=$true; prerelease=$false; target_commitish=$Target}
            if ($release) {
                $release = Invoke-ReleaseApi -Method Patch -Uri "$api/releases/$($release.id)" -Headers $Headers -Payload $payload
            } else {
                $release = Invoke-ReleaseApi -Method Post -Uri "$api/releases" -Headers $Headers -Payload $payload
            }
            $asset = Get-ReleaseAsset $release $Apk.Name
            if ($asset -and $asset.state -ne 'uploaded' -and $release.draft) {
                # Only a failed, incomplete asset on a private draft can be removed.
                Invoke-ReleaseApi -Method Delete -Uri "$api/releases/assets/$($asset.id)" -Headers $Headers | Out-Null
                $asset = $null
            }
            if (-not $asset) {
                $asset = Invoke-ReleaseApi -Method Post -Uri "https://uploads.github.com/repos/$Repository/releases/$($release.id)/assets?name=$($Apk.Name)" -Headers $Headers -InFile $Apk.Path
            }
            Assert-ReleaseAsset $asset $Apk
            $publish = @{draft=$false; prerelease=$false; name=$Title; body=$Notes; make_latest='true'}
            Invoke-ReleaseApi -Method Patch -Uri "$api/releases/$($release.id)" -Headers $Headers -Payload $publish | Out-Null
            return Test-PublishedRelease $Repository $Tag $Title $Notes $Apk $Headers
        } catch {
            if ($attempt -eq 3 -or -not (Test-ReleaseTransientFailure $_)) { throw }
            Write-Host "Connection interrupted; checking existing release before retry ($attempt/3)."
            Start-Sleep -Seconds $attempt
        }
    }
}

function Assert-ReleaseSource {
    param([string]$Root, $Version, $Config)
    if ((Invoke-ReleaseNative git @('-C',$Root,'status','--porcelain')).Output) {
        throw 'Commit reviewed source, version numbers and release notes before publishing.'
    }
    $branch = (Invoke-ReleaseNative git @('-C',$Root,'branch','--show-current')).Output
    if ($branch -ne $Config.branch) { throw "Publish from the $($Config.branch) branch." }
    $gradle = Get-Content -LiteralPath (Join-Path $Root 'app/build.gradle.kts') -Raw
    if ($gradle -notmatch ('versionName\s*=\s*tagVersionName\s*\?:\s*"' + [regex]::Escape($Version.Name) + '"') -or
        $gradle -notmatch ('versionCode\s*=\s*tagVersionCode\s*\?:\s*' + $Version.Code + '\b')) {
        throw 'Checked-in versionName/versionCode must match the requested version.'
    }
    $commit = (Invoke-ReleaseNative git @('-C',$Root,'rev-parse','HEAD')).Output
    $existing = Invoke-ReleaseNative git @('-C',$Root,'rev-parse','--verify',"$($Version.SourceTag)^{}") -AllowFailure
    if ($existing.ExitCode -eq 0 -and $existing.Output -ne $commit) {
        throw 'This version tag belongs to another commit. Use a new patch version or -OnlyModule for backfill.'
    }
    return $commit
}

function Push-ReleaseSource {
    param([string]$Root, $Version, $Config, [string]$Commit)
    Invoke-ReleaseNative git @('-C',$Root,'fetch','origin','--tags') | Out-Null
    $behind = (Invoke-ReleaseNative git @('-C',$Root,'rev-list','--count',"HEAD..origin/$($Config.branch)")).Output
    if ([int]$behind -gt 0) { throw 'origin has newer commits. Integrate them before publishing.' }
    $tag = Invoke-ReleaseNative git @('-C',$Root,'rev-parse','--verify',"$($Version.SourceTag)^{}") -AllowFailure
    if ($tag.ExitCode -ne 0) {
        Invoke-ReleaseNative git @('-C',$Root,'tag','-a',$Version.SourceTag,'-m',"$($Config.appName) $($Version.Name)",$Commit) | Out-Null
    } elseif ($tag.Output -ne $Commit) { throw 'Refusing to move an existing version tag.' }
    Invoke-ReleaseNative git @('-C',$Root,'push','--atomic','origin',"HEAD:refs/heads/$($Config.branch)","refs/tags/$($Version.SourceTag)") | Out-Null
}

# Read the tagged Git blob through its binary stdout stream. Do not decode
# it with PowerShell's console code page or apply checkout line-ending filters.
function Copy-ReleaseModuleDocs {
    param([string]$Root, [string]$SourceTag, [string]$Destination)
    foreach ($entry in @(@('module-README.md','README.md'),@('docs/module-SUMMARY.txt','SUMMARY'))) {
        $expected = (Invoke-ReleaseNative git @('-C',$Root,'rev-parse',"${SourceTag}:$($entry[0])")).Output
        if ($expected -notmatch '^(?:[0-9a-f]{40}|[0-9a-f]{64})$') {
            throw "Invalid module documentation blob: $($entry[0])"
        }
        $start = [Diagnostics.ProcessStartInfo]::new()
        $start.FileName = 'git'
        $start.WorkingDirectory = $Root
        $start.Arguments = "cat-file blob $expected"
        $start.UseShellExecute = $false
        $start.RedirectStandardOutput = $true
        $start.RedirectStandardError = $true
        $start.CreateNoWindow = $true
        $process = [Diagnostics.Process]::Start($start)
        $buffer = [IO.MemoryStream]::new()
        try {
            $errors = $process.StandardError.ReadToEndAsync()
            $process.StandardOutput.BaseStream.CopyTo($buffer)
            $process.WaitForExit()
            if ($process.ExitCode -ne 0) { throw "Reading module documentation blob failed: $($errors.GetAwaiter().GetResult())" }
            $target = Join-Path $Destination $entry[1]
            [IO.File]::WriteAllBytes($target,$buffer.ToArray())
            $actual = (Invoke-ReleaseNative git @('-C',$Root,'hash-object','--no-filters',$target)).Output
            if ($actual -ne $expected) { throw "Module documentation byte verification failed: $($entry[1])" }
        } finally {
            $buffer.Dispose()
            $process.Dispose()
        }
    }
}

function Sync-ReleaseModuleDocs {
    param([string]$Root, $Version, $Config)
    $directory = Join-Path $Root '.local/release-module-repo'
    if (-not (Test-Path -LiteralPath $directory)) {
        New-Item -ItemType Directory -Force -Path (Split-Path $directory -Parent) | Out-Null
        Invoke-ReleaseNative git @('clone','--depth','1',"https://github.com/$($Config.moduleRepository).git",$directory) | Out-Null
    }
    $origin = (Invoke-ReleaseNative git @('-C',$directory,'remote','get-url','origin')).Output
    if ($origin -ne "https://github.com/$($Config.moduleRepository).git") { throw 'Unexpected module checkout origin.' }
    if ((Invoke-ReleaseNative git @('-C',$directory,'status','--porcelain')).Output) { throw 'The module metadata checkout contains local changes.' }
    if ((Invoke-ReleaseNative git @('-C',$directory,'branch','--show-current')).Output -ne $Config.branch) {
        throw 'The module metadata checkout is on an unexpected branch.'
    }
    Invoke-ReleaseNative git @('-C',$directory,'pull','--ff-only','origin',$Config.branch) | Out-Null
    Copy-ReleaseModuleDocs $Root $Version.SourceTag $directory
    if ((Invoke-ReleaseNative git @('-C',$directory,'status','--porcelain')).Output) {
        Invoke-ReleaseNative git @('-C',$directory,'add','--','README.md','SUMMARY') | Out-Null
        $name = (Invoke-ReleaseNative git @('-C',$Root,'log','-1','--format=%an')).Output
        $email = (Invoke-ReleaseNative git @('-C',$Root,'log','-1','--format=%ae')).Output
        Invoke-ReleaseNative git @('-C',$directory,'-c',"user.name=$name",'-c',"user.email=$email",
            'commit','-m',"Sync $($Config.appName) $($Version.Name) module metadata") | Out-Null
    }
    # A previous push may have failed after its commit succeeded.
    Invoke-ReleaseNative git @('-C',$directory,'push','origin',$Config.branch) | Out-Null
}
