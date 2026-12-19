#requires -Version 7.0
using namespace System.Security.Cryptography
using namespace System.Security.Cryptography.X509Certificates

param(
    [Parameter(Mandatory)][string]$Pkcs12,
    [SecureString]$Password = (Read-Host -AsSecureString 'PKCS#12 password')
)
$ErrorActionPreference = 'Stop'
$expected = '0a8ba00b8c79d41cd9b419b2b9d8ad15dbdf31d4b183ae359eec96876fc0912a'
$cert = [X509Certificate2]::new((Resolve-Path -LiteralPath $Pkcs12).Path, $Password, [X509KeyStorageFlags]::EphemeralKeySet)
$privateKey = $publicKey = $null
try {
    if (!$cert.HasPrivateKey -or $cert.GetCertHashString([HashAlgorithmName]::SHA256) -ne $expected) {
        throw 'Unexpected release key'
    }
    $privateKey = [RSACertificateExtensions]::GetRSAPrivateKey($cert)
    $publicKey = [RSACertificateExtensions]::GetRSAPublicKey($cert)
    $challenge = [RandomNumberGenerator]::GetBytes(32)
    $digest = [HashAlgorithmName]::SHA256
    $padding = [RSASignaturePadding]::Pkcs1
    $signature = $privateKey.SignData($challenge, $digest, $padding)
    if (!$publicKey.VerifyData($challenge, $signature, $digest, $padding)) {
        throw 'Key recovery check failed'
    }
    "Verified release certificate and private key operation: $expected"
} finally {
    if ($privateKey) { $privateKey.Dispose() }
    if ($publicKey) { $publicKey.Dispose() }
    $cert.Dispose()
}
