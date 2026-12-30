[CmdletBinding()]
param(
    [ValidateSet('Prepare', 'Verify', 'Publish', 'Archive')]
    [string]$Stage = 'Verify',
    [Parameter(Mandatory)][ValidatePattern('^[0-9]+[.][0-9]+[.][0-9]+$')][string]$Version,
    [string]$Keystore = $env:WATCHCOMPANION_KEYSTORE,
    [string]$KeyAlias = $env:WATCHCOMPANION_KEY_ALIAS,
    [string]$ArchiveRoot = "$PSScriptRoot/../../WatchCompanion-All-APKs",
    [switch]$Offline,
    [switch]$DeviceVerified
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$repo = 'cosmosouo/WatchCompanion'
$tag = "v$Version"
$certificate = 'bfa66689f757f27ba2347a028ec8e5051c14b712cd8a2e7365bf33925316ad4b'
$editions = [ordered]@{ lite = 'cn.watchcompanion.toolbox'; root = 'cn.watchcompanion.toolbox.root' }
$archive = [IO.Path]::GetFullPath((Join-Path $ArchiveRoot $tag))
$project = Split-Path -Parent $PSScriptRoot
$output = Join-Path $project "build/releases/$tag"
$manifest = Join-Path $output 'candidate.json'
$notes = Join-Path $project "release-notes-$Version.md"

function Invoke-Checked([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed (exit $LASTEXITCODE)" }
}

function Get-Sha([string]$Path) {
    (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
}

function Get-Inputs {
    $files = Invoke-Checked git @('-c','core.quotePath=false','ls-files', '-co', '--exclude-standard', '--', 'app/src', 'app/build.gradle',
        'gradle', 'gradlew', 'gradlew.bat', 'gradle.properties', 'settings.gradle', 'LICENSE', 'THIRD-PARTY-NOTICES.txt')
    $lines = foreach ($file in ($files | Sort-Object -Unique)) { "$file $(Get-Sha $file)" }
    $bytes = [Text.Encoding]::UTF8.GetBytes($lines -join [char]10)
    [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($bytes))
}

function Test-Package([string]$Path, [string]$Package) {
    Invoke-Checked $align @('-c', '4', $Path) | Out-Host
    $signature = Invoke-Checked $signer @('verify', '--verbose', '--print-certs', $Path)
    if ($signature -notcontains "Signer #1 certificate SHA-256 digest: $certificate" -or
            $signature -notcontains 'Number of signers: 1' -or !($signature -match '^Verified using v3 scheme .*: true$')) {
        throw "Unexpected signing identity or scheme: $Path"
    }
    $badging = Invoke-Checked $aapt @('dump', 'badging', $Path)
    $expected = "package: name='$Package' versionCode='$versionCode' versionName='$Version'"
    if (!$badging[0].StartsWith($expected) -or ($badging -match '^application-debuggable') -or
            !($badging -match '^launchable-activity:')) { throw "Wrong release variant: $Path" }
}

function Test-BuildReports {
    foreach ($variant in 'LiteDebug','RootDebug','LiteRelease','RootRelease') {
        $total = 0
        foreach ($report in Get-ChildItem "app/build/test-results/test${variant}UnitTest/TEST-*.xml") {
            $suite = ([xml](Get-Content -Raw -LiteralPath $report.FullName)).testsuite
            if ([int]$suite.failures -or [int]$suite.errors -or [int]$suite.skipped) {
                throw "Failed or skipped tests: $($report.Name)"
            }
            $total += [int]$suite.tests
        }
        if (!$total) { throw "Missing tests for $variant" }
        Write-Host "${variant}: $total tests passed"
    }
    foreach ($edition in $editions.Keys) {
        $lint = [xml](Get-Content -Raw -LiteralPath "app/build/reports/lint-results-${edition}Release.xml")
        if (!$lint.SelectSingleNode('/issues') -or $lint.SelectSingleNode('/issues/issue[@severity="Error" or @severity="Fatal"]')) {
            throw "Check $edition release Lint report."
        }
    }
}

function Build-Packages {
    if (!$Keystore -or !$KeyAlias -or !(Test-Path -LiteralPath $Keystore -PathType Leaf)) {
        throw 'Provide -Keystore and -KeyAlias for signing.'
    }
    $before = Get-Inputs
    $gradle = if ($env:WATCHCOMPANION_GRADLE) { $env:WATCHCOMPANION_GRADLE } else { '.\gradlew.bat' }
    $tasks = @('--console=plain', ':app:assembleLiteDebug', ':app:assembleRootDebug',
        ':app:testLiteDebugUnitTest', ':app:testRootDebugUnitTest', ':app:testLiteReleaseUnitTest',
        ':app:testRootReleaseUnitTest', ':app:lintLiteRelease', ':app:lintRootRelease',
        ':app:assembleLiteRelease', ':app:assembleRootRelease')
    if ($Offline) { $tasks += '--offline' }
    Invoke-Checked $gradle $tasks | Out-Host
    Test-BuildReports
    [IO.Directory]::CreateDirectory($output) | Out-Null
    $hashes = [ordered]@{}
    foreach ($edition in $editions.Keys) {
        $name = "WatchCompanion-$Version-$edition-release-signed.apk"
        $unsigned = "app/build/outputs/apk/$edition/release/app-$edition-release-unsigned.apk"
        $signed = Join-Path $output $name
        $options = @('sign', '--ks', $Keystore, '--ks-key-alias', $KeyAlias, '--v4-signing-enabled', 'false')
        if ($env:WATCHCOMPANION_STORE_PASS) { $options += @('--ks-pass', 'env:WATCHCOMPANION_STORE_PASS') }
        if ($env:WATCHCOMPANION_KEY_PASS) { $options += @('--key-pass', 'env:WATCHCOMPANION_KEY_PASS') }
        Invoke-Checked $signer ($options + @('--out', $signed, $unsigned)) | Out-Host
        Test-Package $signed $editions[$edition]
        $hashes[$name] = Get-Sha $signed
    }
    if ((Get-Inputs) -ne $before) { throw 'Build inputs changed during preparation.' }
    @{ version = $Version; code = $versionCode; inputs = $before; hashes = $hashes } |
        ConvertTo-Json | Set-Content -LiteralPath $manifest -Encoding utf8NoBOM
}

function Test-Candidate {
    $candidate = Get-Content -Raw -LiteralPath $manifest | ConvertFrom-Json -AsHashtable
    if ($candidate.hashes.Count -ne 2 -or $candidate.version -ne $Version -or $candidate.code -ne $versionCode -or $candidate.inputs -ne (Get-Inputs)) {
        throw 'Source or version changed. Prepare and test a new candidate.'
    }
    foreach ($edition in $editions.Keys) {
        $name = "WatchCompanion-$Version-$edition-release-signed.apk"
        $path = Join-Path $output $name
        Test-Package $path $editions[$edition]
        $digest = Get-Sha $path
        if ($digest -ne $candidate.hashes[$name]) { throw "Unexpected file hash: $name" }
        Write-Host "$name SHA-256 $digest"
    }
    $candidate.hashes
}

function Get-Release {
    $json = Invoke-Checked gh @('api', "repos/$repo/releases?per_page=100", '--paginate', '--slurp')
    $pages = $json | ConvertFrom-Json -Depth 25 -NoEnumerate
    foreach ($page in $pages) {
        foreach ($release in $page) {
            if ($release.tag_name -ceq $tag) { return $release }
        }
    }
}

function Test-Assets($Release, $Hashes) {
    if (!$Release -or $Release.tag_name -cne $tag -or $Release.assets.Count -ne 2 -or $Release.prerelease) {
        throw 'Expected exactly two stable release APKs for this tag.'
    }
    foreach ($name in $Hashes.Keys) {
        $matchesByName = @($Release.assets | Where-Object name -CEQ $name)
        if ($matchesByName.Count -ne 1 -or $matchesByName[0].state -ne 'uploaded' -or
                $matchesByName[0].digest -ne "sha256:$($Hashes[$name])") { throw "Asset mismatch: $name" }
    }
}

function Publish-Candidate($Hashes) {
    if (!$DeviceVerified) { throw 'Confirm physical-device regression with -DeviceVerified.' }
    if (!(Test-Path -LiteralPath $notes -PathType Leaf) -or !(Get-Item -LiteralPath $notes).Length) { throw "Missing $notes" }
    $branch = Invoke-Checked git @('branch', '--show-current')
    $remote = Invoke-Checked git @('remote', 'get-url', '--push', 'origin')
    if ($remote -notin @("https://github.com/$repo.git", "https://github.com/$repo", "git@github.com:$repo.git") -or
            $branch -ne 'main' -or (Invoke-Checked git @('status', '--porcelain'))) { throw 'Check origin and commit changes on main.' }
    $head = Invoke-Checked git @('rev-parse', 'HEAD')
    $release = Get-Release
    if ($release -and !$release.draft) {
        Test-Assets $release $Hashes
        return
    }
    if ($release -and ($release.prerelease -or @($release.assets | Where-Object {
            !$Hashes.Contains($_.name) -or $_.digest -ne "sha256:$($Hashes[$_.name])"
        }).Count -gt 0)) { throw 'Review existing draft before publishing.' }
    $tagRef = "refs/tags/$tag"
    if (!(Invoke-Checked git @('tag','--list',$tag))) {
        if (Invoke-Checked git @('ls-remote', 'origin', $tagRef)) { throw 'Fetch the existing remote tag before retrying.' }
        Invoke-Checked git @('tag','-a',$tag,'-m',"Release $tag",$head) | Out-Host
    }
    if ((Invoke-Checked git @('rev-parse', "$tagRef^{commit}")) -ne $head) { throw 'Tag points to a different commit.' }
    if ((Invoke-Checked git @('cat-file','-t',$tagRef)) -ne 'tag') { throw 'Expected an annotated tag.' }
    Invoke-Checked git @('push','--atomic','origin','refs/heads/main',$tagRef) | Out-Host
    $refs = Invoke-Checked git @('ls-remote','origin','refs/heads/main',$tagRef,"$tagRef^{}")
    if ($refs -notcontains ($head + [char]9 + 'refs/heads/main') -or $refs -notcontains ($head + [char]9 + "$tagRef^{}")) {
        throw 'Remote branch or annotated tag mismatch.'
    }
    if (!$release) {
        Invoke-Checked gh @('release','create',$tag,'--repo',$repo,'--verify-tag','--draft','--target',$head,
            '--title',"星表互联 $tag",'--notes-file',$notes) | Out-Host
        $release = Get-Release
    }
    if (!$release) { throw 'Cannot locate release draft.' }
    if ($release.draft) {
        foreach ($name in $Hashes.Keys) {
            $existing = @($release.assets | Where-Object name -CEQ $name)
            if (!$existing.Count) {
                Invoke-Checked gh @('release','upload',$tag,(Join-Path $output $name),'--repo',$repo) | Out-Host
            }
        }
        Test-Assets (Get-Release) $Hashes
        Invoke-Checked gh @('release','edit',$tag,'--repo',$repo,'--notes-file',$notes,'--draft=false') | Out-Host
    }
}

function Save-Archive($Hashes) {
    $release = Get-Release
    if (!$release -or $release.draft) { throw 'Publish the verified candidate before archiving.' }
    Test-Assets $release $Hashes
    [IO.Directory]::CreateDirectory($archive) | Out-Null
    foreach ($item in Get-ChildItem -LiteralPath $archive -Filter '*.apk' -File) {
        if ($Hashes.Keys -cnotcontains $item.Name -or (Get-Sha $item.FullName) -ne $Hashes[$item.Name]) {
            throw "Unexpected APK already in archive: $($item.Name)"
        }
    }
    foreach ($name in $Hashes.Keys) {
        $destination = Join-Path $archive $name
        if (!(Test-Path -LiteralPath $destination)) { [IO.File]::Copy((Join-Path $output $name), $destination, $false) }
        if ((Get-Sha $destination) -ne $Hashes[$name]) { throw "Archive mismatch: $destination" }
        Write-Host "Verified $destination"
    }
}

Push-Location $project
try {
    $buildFile = Get-Content -Raw app/build.gradle
    if ($buildFile -notmatch "versionName\s+'([^']+)'" -or $Matches[1] -ne $Version) { throw 'Check versionName.' }
    if ($buildFile -notmatch 'versionCode\s+([0-9]+)') { throw 'Check versionCode.' }
    $versionCode = [int]$Matches[1]
    $sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }
    $tools = Join-Path $sdk 'build-tools/35.0.0'
    $align = Join-Path $tools 'zipalign.exe'
    $signer = Join-Path $tools 'apksigner.bat'
    $aapt = Join-Path $tools 'aapt.exe'
    if ($Stage -eq 'Prepare') { Build-Packages }
    $hashes = Test-Candidate
    if ($Stage -eq 'Publish') { Publish-Candidate $hashes }
    if ($Stage -in 'Publish','Archive') { Save-Archive $hashes }
} finally {
    Pop-Location
}
