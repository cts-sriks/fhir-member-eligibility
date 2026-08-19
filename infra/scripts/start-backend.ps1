<#
.SYNOPSIS
  Start the eligibility backend for local development.

.DESCRIPTION
  Encapsulates the setup that is easy to get wrong, each item learned the hard way:

    * JAVA_HOME must be set. Maven requires it even when javac is already on PATH.
    * Datasource settings are passed as --spring.* run arguments rather than environment variables.
      Environment variables do not reliably reach the JVM that spring-boot:run forks — a restart that
      looked identical to a working one failed with "url attribute is not specified".
    * Authentication is off by default here (the noauth profile): no token, every request attributed to
      a fixed dev representative. Authorization is NOT off — the payer-scope filter still runs, so the
      FR-029/FR-035 behaviour on show is the real one. Pass -RequireAuth for the token path, which loads
      the dev JwtDecoder; without it SecurityConfig's resource server has no way to validate a token.
    * The source of record defaults to the classpath fixtures, because Docker is not available here and
      a HAPI container is the only other option. This is not a stub: real FHIR JSON parsed by the real
      HAPI parser through the real mappers, then the same determination engine, authorization check, and
      audit write. Only the transport differs. Pass -LiveFhir to point at a real server instead, in
      which case verify-on-startup applies and an unreachable server yields 502 (FR-036).

  Run this yourself rather than letting a tool own the process. A dev server is meant to outlive any
  single session, and a lifecycle owned elsewhere is one you cannot see or stop.

.PARAMETER Port
  HTTP port. Default 8080.

.PARAMETER AppPasswordFile
  File holding the eligibility_app password created by provision-local.sql. Read at start time so the
  secret never appears in this script, in shell history, or in version control.

.PARAMETER LiveFhir
  Read from a real FHIR server instead of the classpath fixtures. Requires one to be reachable at
  -FhirBaseUrl; without it every eligibility request returns 502.

.PARAMETER RequireAuth
  Require a bearer token. Mint one with mint-dev-token.ps1. Off by default for local development.

.PARAMETER PayerScope
  Payers the fixed no-auth representative may serve. Narrow it to exercise the FR-035 refusal path.

.EXAMPLE
  .\infra\scripts\start-backend.ps1
.EXAMPLE
  .\infra\scripts\start-backend.ps1 -RequireAuth
.EXAMPLE
  .\infra\scripts\start-backend.ps1 -LiveFhir -FhirBaseUrl http://localhost:8090/fhir -VerifyFhir
#>
[CmdletBinding()]
param(
  [int]      $Port            = 8080,
  [string]   $AppPasswordFile = "$env:TEMP\.elig_app_pw",
  [string]   $FhirBaseUrl     = 'http://localhost:8090/fhir',
  [switch]   $VerifyFhir,
  [switch]   $LiveFhir,
  [switch]   $RequireAuth,
  [string[]] $PayerScope      = @('payer-example-health', 'payer-other-health'),
  [string]   $MavenHome       = 'C:\Data\apache-maven-3.9.14-bin\apache-maven-3.9.14'
)

$ErrorActionPreference = 'Stop'
$repoRoot = Resolve-Path (Join-Path $PSScriptRoot '..\..')

# --- JAVA_HOME ---------------------------------------------------------------
if (-not $env:JAVA_HOME) {
  $javac = (Get-Command javac -ErrorAction SilentlyContinue).Source
  if (-not $javac) { throw 'No JDK found. Install a JDK 17 and set JAVA_HOME.' }
  $env:JAVA_HOME = Split-Path (Split-Path $javac -Parent) -Parent
  Write-Host "JAVA_HOME derived as $env:JAVA_HOME"
}

$mvn = Join-Path $MavenHome 'bin\mvn.cmd'
if (-not (Test-Path $mvn)) { throw "Maven not found at $mvn. Pass -MavenHome." }

# --- credentials -------------------------------------------------------------
if (-not (Test-Path $AppPasswordFile)) {
  throw "Password file not found: $AppPasswordFile`n" +
        'Run infra/sql-server/provision-local.sql first and save the app password there.'
}
$pw = (Get-Content $AppPasswordFile -Raw).Trim()

# --- port check --------------------------------------------------------------
# Failing here beats Tomcat's own "port in use" trace, and stops a second instance quietly competing
# for the same audit database.
if (Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue) {
  throw "Port $Port is already in use. Run stop-services.ps1, or pass a different -Port."
}

$jdbcBase = 'jdbc:sqlserver://localhost:1433;databaseName={0};encrypt=true;trustServerCertificate=true'
$jdbc       = $jdbcBase -f 'eligibility_audit'
$jdbcSource = $jdbcBase -f 'eligibility_source'

# The db profile swaps HapiEligibilityRepository for SqlServerEligibilityRepository. Exactly one
# implementation of the port exists either way — two would let the two modes read different data.
# noauth replaces the security chain outright; NoAuthSecurityConfig refuses to start without dev.
$profileList = @('dev')
if (-not $LiveFhir)    { $profileList += 'db' }
if (-not $RequireAuth) { $profileList += 'noauth' }
$profiles = $profileList -join ','

$runArgs = @(
  "--server.port=$Port"
  "--spring.profiles.active=$profiles"
  "--eligibility.fhir.base-url=$FhirBaseUrl"
  "--eligibility.fhir.verify-on-startup=$([string]$VerifyFhir.IsPresent.ToString().ToLower())"
  # The application principal: INSERT/SELECT only, DENY UPDATE/DELETE. Never sa — DENY does not bind
  # sysadmin, so a sysadmin connection would silently void the append-only audit guarantee.
  "--spring.datasource.url=$jdbc"
  '--spring.datasource.username=eligibility_app'
  "--spring.datasource.password=$pw"
  # Flyway runs as the migration principal so DDL rights never sit on the application login.
  "--spring.flyway.url=$jdbc"
  '--spring.flyway.user=eligibility_migrator'
  "--spring.flyway.password=$pw"
  # The source of record. Same login, different database, and only SELECT is granted there — see
  # provision-source.sql. Flyway does NOT run against this one: the membership dataset is owned by
  # whoever maintains it, not by this service.
  "--eligibility.source.datasource.url=$jdbcSource"
  '--eligibility.source.datasource.username=eligibility_app'
  "--eligibility.source.datasource.password=$pw"
  '--eligibility.dev.jwt-secret=local-dev-only-secret-not-for-any-real-deployment'
  # Read only under the noauth profile. Authorization still applies to this scope, so narrowing it is
  # how the FR-035 refusal path gets exercised without minting a second token.
  "--eligibility.dev.no-auth-payer-scope=$($PayerScope -join ',')"
) -join ' '

Write-Host "Starting backend on http://localhost:$Port (profiles: $profiles)"
if ($LiveFhir) {
  Write-Host "Source of record: FHIR server at $FhirBaseUrl" -ForegroundColor Cyan
  if (-not $VerifyFhir) {
    Write-Host 'FHIR verification disabled: eligibility requests return 502 until that server is reachable.' -ForegroundColor Yellow
  }
} else {
  Write-Host 'Source of record: SQL Server eligibility_source (SELECT-only for the app).' -ForegroundColor Cyan
  Write-Host 'Synthetic members only - no real member data. Load it with:' -ForegroundColor Yellow
  Write-Host '  sqlcmd -S localhost,1433 -E -C -i infra/sql-server/provision-source.sql' -ForegroundColor DarkGray
  Write-Host '  sqlcmd -S localhost,1433 -E -C -d eligibility_source -i infra/sql-server/source-data.sql' -ForegroundColor DarkGray
}
if ($RequireAuth) {
  Write-Host 'Auth: bearer token REQUIRED. Mint one with mint-dev-token.ps1.' -ForegroundColor Cyan
} else {
  Write-Host "Auth: DISABLED. Every request is attributed to dev-rep-001, payer scope $($PayerScope -join ', ')." -ForegroundColor Yellow
  Write-Host 'Payer-scope authorization still applies — only authentication is bypassed.' -ForegroundColor DarkGray
}

Push-Location $repoRoot
try {
  & $mvn -f backend\pom.xml -B spring-boot:run "-Dspring-boot.run.arguments=$runArgs"
} finally {
  Pop-Location
}
