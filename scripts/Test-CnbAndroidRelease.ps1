#Requires -Version 7.0
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Publish-CnbAndroidRelease.ps1')

function Assert-Equal($Actual, $Expected) {
    if ($Actual -cne $Expected) { throw "Expected '$Expected', got '$Actual'." }
}

function Assert-Fails([scriptblock] $Action, [string] $Message) {
    try { & $Action } catch {
        if ($_.Exception.Message -notlike "*$Message*") { throw }
        return
    }
    throw "Expected failure containing '$Message'."
}

$tag = 'v1.0.22'
$names = @(
    "Mochi-$tag-arm64-v8a.apk",
    "Mochi-$tag-armeabi-v7a.apk",
    "Mochi-$tag-x86.apk",
    "Mochi-$tag-x86_64.apk",
    "Mochi-$tag-universal.apk",
    "Mochi-Mijia-Extension-$tag.apk",
    "Mochi-Termux-Extension-$tag.apk",
    "Mochi-WebDAV-Extension-$tag.apk",
    "Mochi-$tag-SHA256SUMS.txt"
)
$source = @{
    tag_name = $tag
    draft = $false
    prerelease = $false
    assets = @($names | ForEach-Object {
        @{
            name = $_
            state = 'uploaded'
            size = 4
            digest = 'sha256:' + ('a' * 64)
            browser_download_url = "https://github.com/gongpx20069/hi-mochi/releases/download/$tag/$_"
        }
    })
}

Assert-CnbRepository 'example/mobile/mochi'
foreach ($bad in @('', 'https://cnb.cool/example/mochi', 'example/../mochi', 'example/mochi?x', '/example/mochi')) {
    Assert-Fails { Assert-CnbRepository $bad } 'organization/repository'
}
$plan = @(Get-MirrorAssetPlan $source $tag)
Assert-Equal $plan.Count 9
Assert-Equal $plan[0].name "Mochi-$tag-arm64-v8a.apk"
$haName = "Mochi-HomeAssistant-Extension-$tag.apk"
$source.assets += @{
    name = $haName
    state = 'uploaded'
    size = 4
    digest = 'sha256:' + ('b' * 64)
    browser_download_url = "https://github.com/gongpx20069/hi-mochi/releases/download/$tag/$haName"
}
Assert-Equal @(Get-MirrorAssetPlan $source $tag).Count 10
$workBuddyName = "Mochi-WorkBuddy-Extension-$tag.apk"
$source.assets += @{
    name = $workBuddyName
    state = 'uploaded'
    size = 4
    digest = 'sha256:' + ('c' * 64)
    browser_download_url = "https://github.com/gongpx20069/hi-mochi/releases/download/$tag/$workBuddyName"
}
$currentPlan = @(Get-MirrorAssetPlan $source $tag)
Assert-Equal $currentPlan.Count 11
Assert-Equal ($currentPlan.name -ccontains $workBuddyName) $true
$headsetName = "Mochi-Headset-Extension-$tag.apk"
$source.assets += @{
    name = $headsetName
    state = 'uploaded'
    size = 4
    digest = 'sha256:' + ('d' * 64)
    browser_download_url = "https://github.com/gongpx20069/hi-mochi/releases/download/$tag/$headsetName"
}
$headsetPlan = @(Get-MirrorAssetPlan $source $tag)
Assert-Equal $headsetPlan.Count 12
Assert-Equal ($headsetPlan.name -ccontains $headsetName) $true
$source.body = '更新说明 / Release notes'
$index = New-CnbReleaseIndex $source $headsetPlan | ConvertFrom-Json
Assert-Equal $index.body $source.body
Assert-Equal $index.tag_name $tag
Assert-Equal $index.assets.Count 12
Assert-Equal $index.assets[-1].browser_download_url $source.assets[-1].browser_download_url
Assert-Equal $index.assets[-1].sha256 ('d' * 64)
$source.assets = @($source.assets | Where-Object { $_.name -cne $headsetName })
$source.assets[-1].browser_download_url = 'https://example.invalid/workbuddy.apk'
Assert-Fails { Get-MirrorAssetPlan $source $tag } 'Invalid GitHub release asset'
$source.assets = @($source.assets | Where-Object { $_.name -cne $workBuddyName })
$source.assets[-1].browser_download_url = 'https://example.invalid/ha.apk'
Assert-Fails { Get-MirrorAssetPlan $source $tag } 'Invalid GitHub release asset'
$source.assets = @($source.assets | Where-Object { $_.name -cne $haName })
$source.assets[0].browser_download_url = 'https://example.invalid/application.apk'
Assert-Fails { Get-MirrorAssetPlan $source $tag } 'Invalid GitHub release asset'
$source.assets[0].browser_download_url = "https://github.com/gongpx20069/hi-mochi/releases/download/$tag/$($names[0])"
$source.prerelease = $true
Assert-Fails { Get-MirrorAssetPlan $source $tag } 'stable Mochi'
$source.prerelease = $false
$source.assets += $source.assets[0]
Assert-Fails { Get-MirrorAssetPlan $source $tag } 'duplicate'
$source.assets = @($source.assets | Select-Object -First 9)
$completeAssets = $source.assets
foreach ($abi in @('armeabi-v7a', 'x86', 'x86_64', 'universal')) {
    $source.assets = @($completeAssets | Where-Object { $_.name -cne "Mochi-$tag-$abi.apk" })
    Assert-Fails { Get-MirrorAssetPlan $source $tag | Out-Null } "Missing or duplicate GitHub asset: Mochi-$tag-$abi.apk"
}
$source.assets = $completeAssets
$source.assets[0].digest = ''
Assert-Fails { Get-MirrorAssetPlan $source $tag } 'Invalid GitHub release asset'
$source.assets[0].digest = 'sha256:' + ('a' * 64)

$directory = Join-Path ([IO.Path]::GetTempPath()) ("mochi-cnb-test-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $directory | Out-Null
try {
    $path = Join-Path $directory 'fixture.apk'
    [IO.File]::WriteAllBytes($path, [byte[]] @(80, 75, 3, 4))
    $asset = @{
        name = 'fixture.apk'
        size = 4
        sha256 = (Get-FileHash $path -Algorithm SHA256).Hash.ToLowerInvariant()
    }
    Assert-MirrorFile $path $asset
    [IO.File]::WriteAllBytes($path, [byte[]] @(80, 75, 3, 5))
    Assert-Fails { Assert-MirrorFile $path $asset } 'SHA-256 mismatch'

    $script:httpCalls = @()
    $script:status = 403
    function Invoke-WebRequest {
        $script:httpCalls += $args
        @{ StatusCode = $script:status; Content = '{}'; RawContentLength = 2 }
    }
    Assert-Fails { Invoke-MirrorHttp 'https://cnb.cool/example/mochi' } 'HTTP 403'
    $script:status = 404
    Assert-Equal (Invoke-MirrorHttp 'https://cnb.cool/example/mochi' -AllowMissing) $null
    $script:status = 200
    $result = Invoke-MirrorHttp 'https://cnb.cool/example/mochi'
    Assert-Equal ($result -is [hashtable]) $true
    Remove-Item Function:Invoke-WebRequest

    $script:confirmedUrl = $null
    function Invoke-MirrorHttp {
        param($Uri, $Method, $Headers, $Body, $InFile, $OutFile, [switch] $AllowMissing)
        Assert-Equal $Headers $null
        $script:confirmedUrl = $Uri
        [IO.File]::WriteAllBytes($OutFile, [byte[]] @(80, 75, 3, 4))
    }
    Confirm-CnbMirrorAsset 'example/mochi' $tag $asset $path | Out-Null
    Assert-Equal $script:confirmedUrl "https://cnb.cool/example/mochi/-/releases/download/$tag/fixture.apk"

    $script:calls = @()
    $script:upload = @{
        upload_url = 'https://bucket.cos.ap-shanghai.myqcloud.com/fixture'
        verify_url = 'https://api.cnb.cool/example/mochi/-/releases/release-id/asset-upload-confirmation/token/file'
    }
    function Invoke-CnbApi {
        param($Repository, $Resource, $Method, $Body, [switch] $AllowMissing)
        $script:calls += @{ resource = $Resource; method = $Method; body = $Body }
        if ($Resource.EndsWith('/asset-upload-url')) { return $script:upload }
    }
    function Invoke-MirrorHttp {
        param($Uri, $Method, $Headers, $Body, $InFile, $OutFile, [switch] $AllowMissing)
        Assert-Equal $Headers $null
        Assert-Equal $Method 'PUT'
        Assert-Equal $InFile $path
    }
    Send-CnbMirrorAsset 'example/mochi' 'release-id' $asset $path
    Assert-Equal $script:calls[0].body.overwrite $false
    Assert-Equal $script:calls[0].body.ttl 0
    Assert-Equal $script:calls[1].method 'POST'
    $script:upload.upload_url = 'https://example.invalid/upload'
    Assert-Fails { Send-CnbMirrorAsset 'example/mochi' 'release-id' $asset $path } 'untrusted upload'
    $script:upload.upload_url = 'https://asset.cnb.cool/upload'
    $script:upload.verify_url = 'https://api.cnb.cool/other/project/-/releases/id/asset-upload-confirmation/t/f'
    Assert-Fails { Send-CnbMirrorAsset 'example/mochi' 'release-id' $asset $path } 'untrusted confirmation'
    $script:upload.verify_url = 'https://api.cnb.cool/example/mochi/-/releases/release-id/asset-upload-confirmation/../../other'
    Assert-Fails { Send-CnbMirrorAsset 'example/mochi' 'release-id' $asset $path } 'untrusted confirmation'

    $environmentNames = @(
        'CNB_TOKEN', 'GIT_CONFIG_COUNT', 'GIT_CONFIG_KEY_0', 'GIT_CONFIG_VALUE_0', 'GIT_TERMINAL_PROMPT'
    )
    $savedEnvironment = @{}
    foreach ($name in $environmentNames) {
        $savedEnvironment[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
    }
    $savedExitCode = Get-Variable LASTEXITCODE -Scope Global -ValueOnly -ErrorAction SilentlyContinue
    $script:pushExit = 0
    function git {
        $global:LASTEXITCODE = 0
        if ($args[0] -eq 'rev-parse') {
            if ($args[1] -eq 'FETCH_HEAD') { return ('a' * 40) }
            return ('b' * 40)
        }
        if ($args -contains 'push') {
            Assert-Equal $env:GIT_CONFIG_KEY_0 'http.https://cnb.cool/example/mochi.extraheader'
            Assert-Equal ($args -contains '--force') $false
            Assert-Equal $args[-1] (('a' * 40) + ':refs/tags/v1.0.22')
            $global:LASTEXITCODE = $script:pushExit
        }
    }
    try {
        $env:CNB_TOKEN = 'synthetic-test-only'
        $env:GIT_CONFIG_COUNT = '0'
        $env:GIT_CONFIG_KEY_0 = 'test-original-key'
        $env:GIT_CONFIG_VALUE_0 = 'test-original-value'
        Assert-Equal (Sync-CnbSourceTag 'example/mochi' $tag) ('b' * 40)
        Assert-Equal $env:GIT_CONFIG_COUNT '0'
        Assert-Equal $env:GIT_CONFIG_VALUE_0 'test-original-value'
        $script:pushExit = 1
        Assert-Fails { Sync-CnbSourceTag 'example/mochi' $tag } 'source tag push failed'
        Assert-Equal $env:GIT_CONFIG_KEY_0 'test-original-key'
        Assert-Equal $env:GIT_CONFIG_VALUE_0 'test-original-value'
    } finally {
        Remove-Item Function:git
        $global:LASTEXITCODE = $savedExitCode
        foreach ($name in $environmentNames) {
            [Environment]::SetEnvironmentVariable($name, $savedEnvironment[$name], 'Process')
        }
    }

    $script:mirrorRelease = @{
        id = 'release-id'
        tag_name = $tag
        draft = $true
        prerelease = $false
        assets = $null
    }
    $script:events = @()
    $script:failVerify = $false
    $script:failDraftVerify = $false
    $script:visibility = 'Public'
    $script:usage = 0L
    $script:releaseMissing = $true
    function Get-MirrorSourceRelease { return $source }
    function Get-CnbMirrorUsage { return $script:usage }
    function Save-MirrorSourceAssets {
        param($ReleaseTag, $Assets, $Directory)
        $script:workDirectory = $Directory
        $script:events += 'download'
    }
    function Sync-CnbSourceTag { $script:events += 'tag'; return ('b' * 40) }
    function Publish-CnbReleaseIndex { $script:events += 'index' }
    function Invoke-CnbApi {
        param($Repository, $Resource, $Method, $Body, [switch] $AllowMissing)
        if (-not $Resource) { return @{ visibility_level = $script:visibility; path = $Repository } }
        if ($Resource -like '/-/releases/tags/*') {
            if ($script:releaseMissing) { return $null }
            return $script:mirrorRelease
        }
        if ($Resource -eq '/-/releases' -and $Method -eq 'POST') {
            Assert-Equal $Body.draft $true
            Assert-Equal $Body.target_commitish ('b' * 40)
            Assert-Equal $Body.make_latest 'false'
            $script:events += 'create'
            return $script:mirrorRelease
        }
        if ($Method -eq 'PATCH') { $script:events += 'publish'; return }
        throw "Unexpected API call in test: $Method $Resource"
    }
    function Send-CnbMirrorAsset { $script:events += 'upload' }
    function Confirm-CnbMirrorAsset {
        param($Repository, $ReleaseTag, $Asset, $Path, [switch] $Authenticated)
        if ($Authenticated) {
            $script:events += 'verify-draft'
            if ($script:failDraftVerify) { throw 'Synthetic draft verification failure.' }
            return
        }
        $script:events += 'verify'
        if ($script:failVerify) { throw 'Synthetic anonymous verification failure.' }
        return 'https://cnb.cool/example/mochi/verified'
    }
    $savedToken = $env:CNB_TOKEN
    $savedSummary = $env:GITHUB_STEP_SUMMARY
    try {
        $env:CNB_TOKEN = 'synthetic-test-only'
        $env:GITHUB_STEP_SUMMARY = ''
        Publish-CnbAndroidRelease $tag 'example/mochi' | Out-Null
        Assert-Equal ($script:events -join ',') ((@('download', 'tag', 'create') + @('upload') * 9 + @('verify-draft') * 9 + @('publish') + @('verify') * 9 + 'index') -join ',')
        Assert-Equal (Test-Path $script:workDirectory) $false
        $script:releaseMissing = $false
        $script:visibility = 'Private'
        Assert-Fails { Publish-CnbAndroidRelease $tag 'example/mochi' } 'public repository'
        $script:visibility = 'Public'
        $script:usage = 20GB
        Assert-Fails { Publish-CnbAndroidRelease $tag 'example/mochi' } 'budget'
        $script:usage = 0L
        $script:events = @()
        $script:failDraftVerify = $true
        Assert-Fails { Publish-CnbAndroidRelease $tag 'example/mochi' } 'draft verification'
        Assert-Equal ($script:events -contains 'publish') $false
        Assert-Equal (Test-Path $script:workDirectory) $false
        $script:failDraftVerify = $false
        $script:failVerify = $true
        Assert-Fails { Publish-CnbAndroidRelease $tag 'example/mochi' } 'anonymous verification'
        Assert-Equal ($script:events -contains 'index') $false
        Assert-Equal (Test-Path $script:workDirectory) $false
        $script:failVerify = $false
        $script:mirrorRelease.draft = $false
        Assert-Fails { Publish-CnbAndroidRelease $tag 'example/mochi' } 'incomplete'
        Assert-Equal (Test-Path $script:workDirectory) $false
        $script:mirrorRelease.assets = @($source.assets | ForEach-Object { @{ name = $_.name; size = $_.size } })
        $script:events = @()
        Publish-CnbAndroidRelease $tag 'example/mochi' | Out-Null
        Assert-Equal ($script:events -join ',') ((@('download', 'tag') + @('verify') * 9 + 'index') -join ',')
        $fullMirrorAssets = $script:mirrorRelease.assets
        $script:mirrorRelease.assets = @($fullMirrorAssets | Where-Object {
            $_.name -ceq "Mochi-$tag-arm64-v8a.apk" -or $_.name -like '*-Extension-*' -or $_.name -like '*-SHA256SUMS.txt'
        })
        $script:events = @()
        Publish-CnbAndroidRelease $tag 'example/mochi' -CompletePublishedRelease | Out-Null
        Assert-Equal ($script:events -join ',') ((@('download', 'tag') + @('verify') * 5 + @('upload') * 4 + @('verify') * 9 + 'index') -join ',')
        $script:events = @()
        $script:failVerify = $true
        Assert-Fails { Publish-CnbAndroidRelease $tag 'example/mochi' -CompletePublishedRelease } 'anonymous verification'
        Assert-Equal ($script:events -contains 'upload') $false
        Assert-Equal (Test-Path $script:workDirectory) $false
        $script:failVerify = $false
        $script:mirrorRelease.assets[-1].size = 5
        $script:events = @()
        Assert-Fails { Publish-CnbAndroidRelease $tag 'example/mochi' -CompletePublishedRelease } 'Conflicting CNB asset'
        Assert-Equal ($script:events -contains 'upload') $false
        $script:mirrorRelease.assets[-1].size = 4
        $script:mirrorRelease.assets = $fullMirrorAssets
        $script:mirrorRelease.assets[0].size = 5
        Assert-Fails { Publish-CnbAndroidRelease $tag 'example/mochi' } 'Conflicting CNB asset'
        Assert-Equal (Test-Path $script:workDirectory) $false
    } finally {
        $env:CNB_TOKEN = $savedToken
        $env:GITHUB_STEP_SUMMARY = $savedSummary
    }
} finally {
    Remove-Item -LiteralPath $directory -Recurse -Force
}
Write-Output 'CNB mirror checks passed: source validation, anonymous verification, upload contracts, failure handling, and cleanup.'
