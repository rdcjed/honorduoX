# Offline release-state tests. Every GitHub request is replaced with an in-memory fake.
$ErrorActionPreference = 'Stop'
. (Join-Path (Split-Path $PSScriptRoot -Parent) 'Release.Common.ps1')
$script:passed = 0

function Assert-Equal($Expected, $Actual, [string]$Message) {
    if ($Expected -ne $Actual) { throw "$Message expected=[$Expected] actual=[$Actual]" }
}
function Assert-Throws([scriptblock]$Action) {
    $thrown = $false
    try { & $Action | Out-Null } catch { $thrown = $true }
    if (-not $thrown) { throw 'Expected the action to stop safely.' }
}
function Test-Case([string]$Name, [scriptblock]$Action) {
    & $Action
    $script:passed++
    Write-Host "PASS $Name"
}
function Reset-Fake {
    $script:apk = [pscustomobject]@{Path='unused.apk'; Name='HonorDuoX-1.2.17.apk'; Size=123; Sha256=('a' * 64)}
    $script:sim = @{
        Release=$null; Events=[Collections.Generic.List[string]]::new()
        CreateTimeout=$false; UploadTimeout=$false; PublishTimeout=$false; WrongHash=$false; DraftsHidden=$true
    }
}
function New-FakeRelease([bool]$Draft) {
    [pscustomobject]@{
        id=77; tag_name='v1.2.17'; name='HonorDuoX 1.2.17'; body='Release notes'
        draft=$Draft; prerelease=$false; assets=@(); html_url='https://github.com/example/module/releases/tag/v1.2.17'
    }
}
function New-FakeAsset([string]$State='uploaded', [string]$Hash=('a' * 64)) {
    [pscustomobject]@{id=8; name=$script:apk.Name; size=123; state=$State; digest=('sha256:'+$Hash)
        browser_download_url='https://github.com/example/module/releases/download/v1.2.17/test.apk'}
}
function Invoke-ReleaseApi {
    param([string]$Method='Get',[string]$Uri,[hashtable]$Headers,$Payload,[string]$InFile)
    if ($Method -eq 'Get' -and $Uri -match '/releases/tags/') {
        if ($script:sim.Release -and (-not $script:sim.Release.draft -or -not $script:sim.DraftsHidden)) {
            return $script:sim.Release
        }
        throw [Net.Http.HttpRequestException]::new('Not found', $null, [Net.HttpStatusCode]::NotFound)
    }
    if ($Method -eq 'Get' -and $Uri -match '/releases\?') {
        if ($script:sim.Release) { return @($script:sim.Release) }
        return @()
    }
    if ($Method -eq 'Post' -and $Uri -match '/releases$') {
        if ($script:sim.Release) { throw 'A duplicate release was attempted.' }
        Assert-Equal $true $Payload.draft 'Create privately'
        $script:sim.Events.Add('create')
        $script:sim.Release = New-FakeRelease $true
        if ($script:sim.CreateTimeout) {
            $script:sim.CreateTimeout = $false
            throw [IO.IOException]::new('Connection lost after draft creation')
        }
        return $script:sim.Release
    }
    if ($Method -eq 'Post' -and $Uri -match '/assets\?') {
        Assert-Equal $true $script:sim.Release.draft 'Upload privately'
        if ($script:sim.Release.assets.Count) { throw 'A duplicate upload was attempted.' }
        $script:sim.Events.Add('upload')
        $hash = if ($script:sim.WrongHash) { 'b' * 64 } else { 'a' * 64 }
        $asset = New-FakeAsset 'uploaded' $hash
        $script:sim.Release.assets = @($asset)
        if ($script:sim.UploadTimeout) {
            $script:sim.UploadTimeout = $false
            throw [IO.IOException]::new('Connection lost after upload')
        }
        return $asset
    }
    if ($Method -eq 'Delete' -and $Uri -match '/assets/8$') {
        Assert-Equal $true $script:sim.Release.draft 'Never delete public assets'
        if ($script:sim.Release.assets[0].state -eq 'uploaded') { throw 'Never delete a completed asset.' }
        $script:sim.Events.Add('delete-incomplete')
        $script:sim.Release.assets = @()
        return
    }
    if ($Method -eq 'Patch' -and $Uri -match '/releases/77$') {
        if (-not $Payload.draft) {
            Assert-ReleaseAsset $script:sim.Release.assets[0] $script:apk
            $script:sim.Events.Add('publish')
        } else { $script:sim.Events.Add('draft') }
        $script:sim.Release.draft = [bool]$Payload.draft
        $script:sim.Release.name = $Payload.name
        $script:sim.Release.body = $Payload.body
        if (-not $Payload.draft -and $script:sim.PublishTimeout) {
            $script:sim.PublishTimeout = $false
            throw [IO.IOException]::new('Connection lost after publication')
        }
        return $script:sim.Release
    }
    throw "Unexpected fake request: $Method $Uri"
}
function Publish-Fake {
    Publish-ReleaseRepository 'example/module' 'v1.2.17' 'HonorDuoX 1.2.17' 'Release notes' 'commit' $script:apk @{}
}
function Mutation-Count([string]$Name) {
    @($script:sim.Events | Where-Object { $_ -eq $Name }).Count
}

Test-Case 'version calculation and tag conventions' {
    $version = Get-ReleaseVersion '1.2.17'
    Assert-Equal 10217 $version.Code 'Version code'
    Assert-Equal 'v1.2.17' $version.SourceTag 'Source tag'
    Assert-Equal '10217-1.2.17' $version.ModuleTag 'Official tag'
    foreach ($invalid in @('1.2','1.100.0','1.2.100','1.2.17-preview','0.0.0')) {
        Assert-Throws { Get-ReleaseVersion $invalid }
    }
}
Test-Case 'create, upload, verify, then publish' {
    Reset-Fake
    $result = Publish-Fake
    Assert-Equal 'create,upload,publish' ($script:sim.Events -join ',') 'Publishing order'
    Assert-Equal ('a' * 64) $result.Sha256 'Verified hash'
}
Test-Case 'permission failures stop, network failures can retry' {
    try { throw [Net.Http.HttpRequestException]::new('Forbidden', $null, [Net.HttpStatusCode]::Forbidden) }
    catch { Assert-Equal $false (Test-ReleaseTransientFailure $_) 'Do not retry denied access' }
    try { throw [Net.Http.HttpRequestException]::new('Unavailable', $null, [Net.HttpStatusCode]::ServiceUnavailable) }
    catch { Assert-Equal $true (Test-ReleaseTransientFailure $_) 'Retry temporary server failures' }
    try { throw [IO.IOException]::new('Connection lost') }
    catch { Assert-Equal $true (Test-ReleaseTransientFailure $_) 'Retry connection failures' }
}
Test-Case 'repeat invocation performs no writes' {
    Reset-Fake
    Publish-Fake | Out-Null
    $script:sim.Events.Clear()
    Publish-Fake | Out-Null
    Assert-Equal 0 $script:sim.Events.Count 'Idempotent retry'
}
Test-Case 'public APK with different checksum is immutable' {
    Reset-Fake
    $script:sim.Release = New-FakeRelease $false
    $script:sim.Release.assets = @(New-FakeAsset 'uploaded' ('b' * 64))
    Assert-Throws { Publish-Fake }
    Assert-Equal 0 $script:sim.Events.Count 'No cloud mutation'
}
Test-Case 'wrong uploaded bytes remain private' {
    Reset-Fake
    $script:sim.WrongHash = $true
    Assert-Throws { Publish-Fake }
    Assert-Equal $true $script:sim.Release.draft 'Keep failed upload private'
    Assert-Equal 0 (Mutation-Count 'publish') 'No publish'
}
Test-Case 'resume after lost draft-creation response' {
    Reset-Fake
    $script:sim.CreateTimeout = $true
    Publish-Fake | Out-Null
    Assert-Equal 1 (Mutation-Count 'create') 'No duplicate draft'
    Assert-Equal 1 (Mutation-Count 'upload') 'One upload'
    Assert-Equal 1 (Mutation-Count 'publish') 'One publication'
}
Test-Case 'resume after lost upload response' {
    Reset-Fake
    $script:sim.UploadTimeout = $true
    Publish-Fake | Out-Null
    Assert-Equal 1 (Mutation-Count 'upload') 'Reuse uploaded APK'
    Assert-Equal 1 (Mutation-Count 'publish') 'Publish once'
}
Test-Case 'repair only incomplete private draft assets' {
    Reset-Fake
    $script:sim.Release = New-FakeRelease $true
    $script:sim.Release.assets = @(New-FakeAsset 'starter')
    Publish-Fake | Out-Null
    Assert-Equal 1 (Mutation-Count 'delete-incomplete') 'Remove only failed draft upload'
    Assert-Equal 1 (Mutation-Count 'upload') 'Complete upload'
}
Test-Case 'resume after lost publication response' {
    Reset-Fake
    $script:sim.PublishTimeout = $true
    Publish-Fake | Out-Null
    Assert-Equal 1 (Mutation-Count 'create') 'One draft'
    Assert-Equal 1 (Mutation-Count 'upload') 'One upload'
    Assert-Equal 1 (Mutation-Count 'publish') 'Already public release is verified'
}
Test-Case 'resume an old empty public release safely' {
    Reset-Fake
    $script:sim.Release = New-FakeRelease $false
    Publish-Fake | Out-Null
    Assert-Equal 'draft,upload,publish' ($script:sim.Events -join ',') 'Repair order'
}
Test-Case 'changed stable-release notes require a new version' {
    Reset-Fake
    $script:sim.Release = New-FakeRelease $false
    $script:sim.Release.assets = @(New-FakeAsset)
    $script:sim.Release.body = 'Different published notes'
    Assert-Throws { Publish-Fake }
    Assert-Equal 0 $script:sim.Events.Count 'No silent metadata overwrite'
}
Test-Case 'read-only verification performs no writes' {
    Reset-Fake
    $script:sim.Release = New-FakeRelease $false
    $script:sim.Release.assets = @(New-FakeAsset)
    Test-PublishedRelease 'example/module' 'v1.2.17' 'HonorDuoX 1.2.17' 'Release notes' $script:apk @{} | Out-Null
    Assert-Equal 0 $script:sim.Events.Count 'Read only'
}
Test-Case 'module docs preserve tagged UTF-8 bytes' {
    $tempRoot = [IO.Path]::GetFullPath([IO.Path]::GetTempPath())
    $fixture = Join-Path $tempRoot ('honorduox-docs-test-' + [Guid]::NewGuid().ToString('N'))
    $repo = Join-Path $fixture 'repo'
    $destination = Join-Path $fixture 'module'
    try {
        New-Item -ItemType Directory -Force -Path (Join-Path $repo 'docs'),$destination | Out-Null
        Invoke-ReleaseNative git @('-C',$repo,'init','--quiet') | Out-Null
        $encoding = [Text.UTF8Encoding]::new($false)
        $chinese = -join @([char]0x8363,[char]0x8000,[char]0x72B6,[char]0x6001,[char]0x680F)
        $readme = Join-Path $repo 'module-README.md'
        $summary = Join-Path $repo 'docs/module-SUMMARY.txt'
        [IO.File]::WriteAllText($readme,"# $chinese`n`n**MagicOS**`n",$encoding)
        [IO.File]::WriteAllText($summary,"$chinese`n",$encoding)
        $readmeHash = (Get-FileHash -LiteralPath $readme -Algorithm SHA256).Hash
        $summaryHash = (Get-FileHash -LiteralPath $summary -Algorithm SHA256).Hash
        Invoke-ReleaseNative git @('-C',$repo,'-c','core.autocrlf=false','add','--','module-README.md','docs/module-SUMMARY.txt') | Out-Null
        Invoke-ReleaseNative git @('-C',$repo,'-c','user.name=Release Test','-c','user.email=release-test@example.invalid',
            '-c','commit.gpgsign=false','commit','--quiet','-m','Fixture') | Out-Null
        Invoke-ReleaseNative git @('-C',$repo,'tag','v0.0.1') | Out-Null
        [IO.File]::WriteAllText($readme,'Different working tree',$encoding)
        Copy-ReleaseModuleDocs $repo 'v0.0.1' $destination
        Assert-Equal $readmeHash (Get-FileHash -LiteralPath (Join-Path $destination 'README.md') -Algorithm SHA256).Hash 'README tagged byte equality'
        Assert-Equal $summaryHash (Get-FileHash -LiteralPath (Join-Path $destination 'SUMMARY') -Algorithm SHA256).Hash 'SUMMARY tagged byte equality'
    } finally {
        if (Test-Path -LiteralPath $fixture) {
            $resolved = (Resolve-Path -LiteralPath $fixture).Path
            if ($resolved -ne [IO.Path]::GetFullPath($fixture) -or -not $resolved.StartsWith($tempRoot,[StringComparison]::OrdinalIgnoreCase)) {
                throw 'Unexpected fixture cleanup path.'
            }
            Remove-Item -LiteralPath $resolved -Recurse -Force
        }
    }
}
Write-Host "$script:passed offline release tests passed. No network requests were made."
