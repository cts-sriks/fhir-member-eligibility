<#
.SYNOPSIS
  Email the phase/task status report via Outlook.

.DESCRIPTION
  Regenerates the report from tasks.md, then hands it to Outlook through COM. Regenerating every time
  is the point: a status mail assembled by hand drifts from the task file immediately, and its only
  value is that the numbers are true.

  Defaults to -Draft, which opens the mail for review instead of sending it. Mail leaves the building
  and cannot be recalled, so the reviewable path is the default and sending is opt-in — pass -Send
  when you actually want it delivered.

  Requires classic Outlook. The "new Outlook" store app exposes no COM automation interface; if COM is
  unavailable this falls back to writing the report to disk and tells you where it is.

.PARAMETER To
  Recipient. Defaults to the address this report is normally sent to.

.PARAMETER Send
  Send immediately instead of opening a draft.

.EXAMPLE
  .\infra\scripts\send-status-report.ps1
.EXAMPLE
  .\infra\scripts\send-status-report.ps1 -Send
#>
[CmdletBinding()]
param(
  [string] $To      = 'srikanth.lakshmanan@cognizant.com',
  [string] $Subject = '',
  [switch] $Send
)

$ErrorActionPreference = 'Stop'
$repo = Resolve-Path (Join-Path $PSScriptRoot '..\..')

# --- regenerate ---------------------------------------------------------------
$python = (Get-Command python -ErrorAction SilentlyContinue).Source
if (-not $python) { throw 'python not found on PATH; cannot regenerate the report.' }

$tmp = [System.IO.Path]::GetTempPath()
& $python (Join-Path $repo 'infra\scripts\build-status-report.py') $tmp
if ($LASTEXITCODE -ne 0) { throw "report generation failed with exit code $LASTEXITCODE" }

$htmlPath = Join-Path $tmp 'status-report.html'
if (-not (Test-Path $htmlPath)) { throw "expected generated HTML at $htmlPath" }
$body = Get-Content $htmlPath -Raw -Encoding UTF8

# Pull the headline figure out of the generated markdown so the subject cannot disagree with the body.
$md = Get-Content (Join-Path $repo 'docs\status-report.md') -Raw
$headline = if ($md -match '\*\*Overall:\*\*\s*(\d+ of \d+ tasks complete \(\d+%\))') { $Matches[1] } else { 'status update' }
if (-not $Subject) { $Subject = "Eligibility Search - implementation status - $headline" }

# --- deliver ------------------------------------------------------------------
$outlook = $null
try {
  $outlook = New-Object -ComObject Outlook.Application
} catch {
  Write-Warning "Outlook COM unavailable: $($_.Exception.Message)"
  Write-Host ''
  Write-Host 'The report is still on disk:'
  Write-Host "  markdown : $(Join-Path $repo 'docs\status-report.md')"
  Write-Host "  html     : $htmlPath"
  Write-Host 'Attach or paste it manually, or install/use classic Outlook for COM automation.'
  exit 2
}

try {
  $mail = $outlook.CreateItem(0)   # 0 = olMailItem
  $mail.To = $To
  $mail.Subject = $Subject
  $mail.HTMLBody = $body

  # The markdown copy rides along: the HTML body is for reading, the attachment is for keeping.
  $mdPath = Join-Path $repo 'docs\status-report.md'
  if (Test-Path $mdPath) { [void]$mail.Attachments.Add($mdPath) }

  if ($Send) {
    $mail.Send()
    Write-Host "sent to $To"
    Write-Host "subject: $Subject"
  } else {
    $mail.Display($false)   # non-modal, so this script does not block on the window
    Write-Host "draft opened for review, addressed to $To"
    Write-Host 'Review it and press Send. Re-run with -Send to skip the review step.'
  }
} finally {
  if ($outlook) { [void][System.Runtime.InteropServices.Marshal]::ReleaseComObject($outlook) }
}
