<#
.SYNOPSIS
  Mint a development bearer token for the Query Mode UI.

.DESCRIPTION
  Signs an HS256 JWT with the dev shared secret that DevJwtConfig accepts under the "dev" profile.

  This exists ONLY because there is no local identity provider. It is not a login, and the secret it
  signs with is accepted by nothing outside the dev profile — production supplies OIDC_ISSUER_URI and
  Spring validates real signatures, issuer, and expiry, at which point DevJwtConfig is never loaded.

  The payer_scope claim is what the authorization check reads (FR-029). Note that an empty or absent
  claim grants access to nothing rather than everything: a token that forgot to say what it may do is
  allowed to do nothing.

  Scope values are FHIR Organization logical ids, because that is what CoverageMapper derives a PayerId
  from — Coverage.payor points at an Organization, and the authorization check compares the two directly.
  An abbreviation like "EXH" looks like a payer code but matches nothing, and the whole result is a 403
  that reads as a bug in authorization rather than a mismatched claim.

.EXAMPLE
  .\infra\scripts\mint-dev-token.ps1
.EXAMPLE
  # A rep authorized for both payers, so Schmidt's primary and secondary are both visible (FR-026).
  .\infra\scripts\mint-dev-token.ps1 -PayerScope payer-example-health,payer-other-health
.EXAMPLE
  # A rep scoped to a payer the member is not with — exercises the FR-035 refusal path.
  .\infra\scripts\mint-dev-token.ps1 -Subject rep-002 -PayerScope payer-other-health
#>
[CmdletBinding()]
param(
  [string]   $Subject    = 'rep-001',
  # Matches the payer in infra/synthetic-data — see backend/src/main/resources/fixtures.
  [string[]] $PayerScope = @('payer-example-health'),
  [int]      $ValidHours = 8,
  [string]   $Secret     = 'local-dev-only-secret-not-for-any-real-deployment',
  [switch]   $Auditor
)

$ErrorActionPreference = 'Stop'

function ConvertTo-Base64Url([byte[]] $bytes) {
  [Convert]::ToBase64String($bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_')
}

$exp = [int][double]::Parse((Get-Date -Date (Get-Date).AddHours($ValidHours).ToUniversalTime() -UFormat %s))

$claims = [ordered]@{ sub = $Subject; payer_scope = $PayerScope; exp = $exp }
if ($Auditor) {
  # Audit endpoints require the auditor role: a representative may query members but must not read
  # inquiry traces, which contain other representatives' activity.
  $claims['scope'] = 'auditor'
}

$header  = ConvertTo-Base64Url ([Text.Encoding]::UTF8.GetBytes('{"alg":"HS256","typ":"JWT"}'))
$payload = ConvertTo-Base64Url ([Text.Encoding]::UTF8.GetBytes(($claims | ConvertTo-Json -Compress)))

$hmac = [System.Security.Cryptography.HMACSHA256]::new()
try {
  $hmac.Key = [Text.Encoding]::UTF8.GetBytes($Secret)
  $sig = ConvertTo-Base64Url ($hmac.ComputeHash([Text.Encoding]::UTF8.GetBytes("$header.$payload")))
} finally {
  $hmac.Dispose()
}

$jwt = "$header.$payload.$sig"

Write-Host "subject     : $Subject"
Write-Host "payer_scope : $($PayerScope -join ', ')"
Write-Host "expires     : $((Get-Date).AddHours($ValidHours).ToString('u'))"
Write-Host ''
Write-Output $jwt
