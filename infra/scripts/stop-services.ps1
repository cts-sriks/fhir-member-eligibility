<#
.SYNOPSIS
  Stop the local backend and frontend dev servers.

.DESCRIPTION
  Identifies the processes by the port they are listening on rather than by process name. That matters:
  this machine runs many unrelated node processes, and a VS Code Java language server sits alongside
  the application JVM. `Stop-Process -Name java` would take out the editor's language server, and
  `Stop-Process -Name node` would take out a dozen things that have nothing to do with this project.

  Killing by port also walks up to the Maven launcher that forked the application JVM. Stopping only
  the child leaves Maven holding the port, and the next start then fails with a confusing conflict.

.EXAMPLE
  .\infra\scripts\stop-services.ps1
.EXAMPLE
  .\infra\scripts\stop-services.ps1 -Ports 8080,5173,8090
#>
[CmdletBinding()]
param([int[]] $Ports = @(8080, 5173))

# Stop on scripting mistakes, but keep going past a process that has already exited (the -ErrorAction
# SilentlyContinue on each call below). An earlier version used 'Continue' globally, which hid a genuine
# error in this script — an assignment to the read-only $pid — for as long as it existed.
$ErrorActionPreference = 'Stop'

foreach ($port in $Ports) {
  $conns = Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue
  if (-not $conns) {
    Write-Host "port $port : nothing listening"
    continue
  }

  # NOT $pid — that is a read-only automatic variable holding this shell's own process id. Assigning to
  # it in a foreach throws, and with $ErrorActionPreference = 'Continue' the loop body never ran: the
  # script reported "STILL LISTENING" and looked like the kill had merely failed.
  foreach ($targetPid in ($conns.OwningProcess | Select-Object -Unique)) {
    $proc = Get-CimInstance Win32_Process -Filter "ProcessId=$targetPid" -ErrorAction SilentlyContinue
    if (-not $proc) { continue }

    Write-Host "port $port : stopping pid $targetPid ($($proc.Name))"

    # Walk up one level: spring-boot:run forks the app JVM from a Maven JVM. Leaving the parent alive
    # keeps the port bound and makes the next start fail for a reason that looks unrelated.
    $parent = Get-CimInstance Win32_Process -Filter "ProcessId=$($proc.ParentProcessId)" -ErrorAction SilentlyContinue
    if ($parent -and $parent.Name -eq 'java.exe' -and $parent.CommandLine -match 'maven') {
      Write-Host "         also stopping Maven launcher pid $($parent.ProcessId)"
      Stop-Process -Id $parent.ProcessId -Force -ErrorAction SilentlyContinue
    }

    Stop-Process -Id $targetPid -Force -ErrorAction SilentlyContinue
  }
}

Start-Sleep -Seconds 2
Write-Host ''
foreach ($port in $Ports) {
  $still = Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue
  Write-Host "port $port : $(if ($still) { 'STILL LISTENING' } else { 'free' })"
}
