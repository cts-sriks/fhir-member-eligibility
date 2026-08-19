<#
.SYNOPSIS
  Open a Teams chat pre-filled with the current task status.

.DESCRIPTION
  Regenerates the status report from tasks.md, then composes a short Teams message from the real numbers.
  Same reasoning as send-status-report.ps1: a status message typed by hand drifts from the task file
  immediately, and its only value is that the figures are true.

  IMPORTANT — this does NOT send. It opens the Teams compose window addressed to the recipient with the
  message already filled in; you press Send.

  Sending programmatically needs one of two things, neither of which exists on this machine:

    * A Microsoft Graph token with ChatMessage.Send, which requires an Entra app registration and admin
      consent — a tenant decision, not something a local script should provision.
    * An incoming-webhook URL for a channel, which posts as a bot to a *channel* and cannot direct-message
      a person at all.

  The deep link is the honest remaining option: it reaches the right chat with the right text and leaves
  the send action with a human. Unlike the Outlook COM path used for email, Teams exposes no local
  automation interface.

.PARAMETER To
  Recipient UPN or email.

.PARAMETER Show
  Print the message and the URI without launching Teams.

.EXAMPLE
  .\infra\scripts\send-teams-status.ps1
.EXAMPLE
  .\infra\scripts\send-teams-status.ps1 -Show
#>
[CmdletBinding()]
param(
  [string] $To = 'srikanth.lakshmanan@cognizant.com',
  [switch] $Show
)

$ErrorActionPreference = 'Stop'
$repo = Resolve-Path (Join-Path $PSScriptRoot '..\..')

# --- regenerate so the figures cannot disagree with tasks.md -------------------
$python = (Get-Command python -ErrorAction SilentlyContinue).Source
if (-not $python) { throw 'python not found on PATH; cannot regenerate the report.' }

& $python (Join-Path $repo 'infra\scripts\build-status-report.py') ([System.IO.Path]::GetTempPath()) | Out-Null
if ($LASTEXITCODE -ne 0) { throw "report generation failed with exit code $LASTEXITCODE" }

$md = Get-Content (Join-Path $repo 'docs\status-report.md') -Raw

if ($md -notmatch '\*\*Overall:\*\*\s*(\d+) of (\d+) tasks complete \((\d+)%\)') {
  throw 'could not read the overall figure out of docs/status-report.md'
}
$done = $Matches[1]; $total = $Matches[2]; $pct = $Matches[3]

# Phase lines from the summary table, shortened for a chat message. The table is the generated one, so
# a phase added to tasks.md shows up here without touching this script.
$phases = @()
foreach ($line in ($md -split "`r?`n")) {
  if ($line -match '^\|\s*(Phase \d+)\s*—\s*(.+?)\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|') {
    $name = $Matches[2] -replace '^US (\d) — ', 'US$1 ' -replace ':.*$', ''
    $phases += "$name $($Matches[3])/$($Matches[4])"
  }
}

$body = @(
  "Eligibility Search - status $(Get-Date -Format 'ddd d MMM HH:mm')"
  ''
  "$done/$total tasks complete ($pct%)."
  ''
  ($phases -join '  |  ')
  ''
  'Backend http://localhost:8080 and frontend http://localhost:5173 are running against synthetic fixtures - no real member data.'
  ''
  'Full phase/task detail: docs/status-report.md'
) -join "`n"

if ($Show) {
  Write-Host $body
  Write-Host ''
}

# --- compose ------------------------------------------------------------------
Add-Type -AssemblyName System.Web
$uri = 'msteams:/l/chat/0/0?users=' + [System.Web.HttpUtility]::UrlEncode($To) +
       '&message=' + [System.Web.HttpUtility]::UrlEncode($body)

# Deep links are practically capped around 2 KB; past that Teams silently truncates the message, which
# would quietly drop the tail of a status report rather than fail.
if ($uri.Length -gt 2000) {
  Write-Warning "deep link is $($uri.Length) chars; Teams may truncate. Shorten the message."
}

if ($Show) {
  Write-Host "uri ($($uri.Length) chars): $uri"
  exit 0
}

Start-Process $uri
Write-Host "Teams compose window opened, addressed to $To."
# ASCII only: the Windows PowerShell console renders an em-dash from a UTF-8 source file as mojibake.
Write-Host 'Review it and press Send - this script deliberately does not send for you.'
