<#
.SYNOPSIS
  Start the Vite dev server for the rep-facing SPA.

.DESCRIPTION
  Two details worth encoding rather than rediscovering:

    * npm is invoked as npm.cmd. Calling `npm` from PowerShell mangles argument passing — it fails with
      the memorable "Unknown command: pm", having eaten the first character.
    * --strictPort makes a port clash fail loudly. Vite's default is to silently pick the next free
      port, which then breaks the /api proxy the SPA relies on and looks like a backend outage.

  The dev server proxies /api to the backend (see vite.config.ts), so the browser stays same-origin and
  the bearer token is never exposed to a cross-origin preflight.

.EXAMPLE
  .\infra\scripts\start-frontend.ps1
#>
[CmdletBinding()]
param([int] $Port = 5173)

$ErrorActionPreference = 'Stop'
$frontend = Resolve-Path (Join-Path $PSScriptRoot '..\..\frontend')

if (-not (Get-Command node -ErrorAction SilentlyContinue)) {
  throw 'Node.js not found on PATH. Node 22+ is required.'
}

if (Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue) {
  throw "Port $Port is already in use. Run stop-services.ps1, or pass a different -Port."
}

Push-Location $frontend
try {
  if (-not (Test-Path 'node_modules')) {
    Write-Host 'node_modules missing — installing dependencies'
    & npm.cmd install --no-audit --no-fund
    if ($LASTEXITCODE -ne 0) { throw "npm install failed with exit code $LASTEXITCODE" }
  }

  Write-Host "Starting frontend on http://localhost:$Port"
  Write-Host 'Query Mode needs a dev bearer token — mint one with mint-dev-token.ps1' -ForegroundColor Yellow
  & npm.cmd run dev -- --port $Port --strictPort
} finally {
  Pop-Location
}
