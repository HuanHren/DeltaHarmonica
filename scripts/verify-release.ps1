#requires -Version 7.0
param(
    [Parameter(Mandatory)][string]$Apk,
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$Sha256
)
$ErrorActionPreference = 'Stop'
$expected = '0a8ba00b8c79d41cd9b419b2b9d8ad15dbdf31d4b183ae359eec96876fc0912a'
$tools = Join-Path $Sdk 'build-tools/37.0.0'
$path = (Resolve-Path -LiteralPath $Apk).Path
$before = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant()
if ($Sha256 -and $before -ne $Sha256) { throw 'Release file SHA-256 mismatch' }
$signer = Join-Path $tools $(if ($IsWindows) { 'apksigner.bat' } else { 'apksigner' })
$report = @(& $signer verify --verbose --print-certs $path)
if ($LASTEXITCODE -ne 0 -or $report -notcontains 'Number of signers: 1') {
    throw 'Expected exactly one verified release signer'
}
$digests = @($report | Where-Object { $_ -match 'certificate SHA-256 digest:' })
if ($digests.Count -lt 1) { throw 'No signing certificate found' }
foreach ($line in $digests) {
    if ($line -notmatch '^(?:V[0-9.]+ Signer:|Signer #1) certificate SHA-256 digest: ([a-f0-9]{64})\s*$' -or
        $Matches[1] -ne $expected) { throw 'Release signer differs from v2.6.4 and v2.6.5' }
}
$identity = & (Join-Path $tools 'aapt') dump badging $path | Select-String '^package:'
if ($LASTEXITCODE -ne 0 -or $identity.Line -cnotmatch "^package: name='com\.huanhren\.deltaharmonica' versionCode='([0-9]+)'") {
    throw 'Unexpected release package'
}
$code = $Matches[1]
& (Join-Path $tools 'zipalign') -c -P 16 4 $path
if ($LASTEXITCODE -ne 0) { throw 'APK alignment check failed' }
if ((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $before) { throw 'APK changed during verification' }
"versionCode=$code certificate=$expected file=$before"
