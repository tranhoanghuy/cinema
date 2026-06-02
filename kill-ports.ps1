# Find all listening ports and their processes, then kill selected ones

param(
    [int[]]$Ports,        # Kill specific ports: .\kill-ports.ps1 -Ports 8080,3000
    [switch]$All,         # Kill all listening ports: .\kill-ports.ps1 -All
    [switch]$ListOnly     # Just list, no kill: .\kill-ports.ps1 -ListOnly
)

function Get-PortProcesses {
    $connections = netstat -ano | Select-String '^\s+TCP\s+\S+:(\d+)\s+\S+\s+(LISTENING)\s+(\d+)' |
        ForEach-Object {
            $m = $_.Matches[0].Groups
            [PSCustomObject]@{
                Port      = [int]$m[1].Value
                State     = $m[2].Value
                PID       = [int]$m[3].Value
                ProcessName = try { (Get-Process -Id ([int]$m[3].Value) -ErrorAction Stop).Name } catch { 'N/A' }
            }
        } | Sort-Object Port -Unique

    return $connections
}

function Show-Table($entries) {
    Write-Host "`n  PORT    PID     PROCESS" -ForegroundColor Cyan
    Write-Host "  ----    ---     -------" -ForegroundColor Cyan
    foreach ($e in $entries) {
        Write-Host ("  {0,-7} {1,-7} {2}" -f $e.Port, $e.PID, $e.ProcessName)
    }
    Write-Host ""
}

function Kill-ByPID($pid_) {
    try {
        Stop-Process -Id $pid_ -Force -ErrorAction Stop
        Write-Host "  [OK] Killed PID $pid_" -ForegroundColor Green
    } catch {
        Write-Host "  [FAIL] Could not kill PID $pid_: $_" -ForegroundColor Red
    }
}

$entries = Get-PortProcesses

if (-not $entries) {
    Write-Host "No listening TCP ports found." -ForegroundColor Yellow
    exit 0
}

if ($ListOnly -or (-not $All -and -not $Ports)) {
    Write-Host "`nListening ports:" -ForegroundColor White
    Show-Table $entries
    Write-Host "Usage:"
    Write-Host "  .\kill-ports.ps1 -ListOnly              # list only"
    Write-Host "  .\kill-ports.ps1 -Ports 8080,3000       # kill specific ports"
    Write-Host "  .\kill-ports.ps1 -All                   # kill all listening ports"
    exit 0
}

if ($Ports) {
    $targets = $entries | Where-Object { $Ports -contains $_.Port }
    if (-not $targets) {
        Write-Host "None of the specified ports are listening." -ForegroundColor Yellow
        exit 0
    }
    Write-Host "`nTargeted ports:" -ForegroundColor White
    Show-Table $targets
    $confirm = Read-Host "Kill these $($targets.Count) process(es)? [y/N]"
    if ($confirm -match '^[yY]$') {
        foreach ($t in $targets) { Kill-ByPID $t.PID }
    } else {
        Write-Host "Aborted." -ForegroundColor Yellow
    }
    exit 0
}

if ($All) {
    Write-Host "`nAll listening ports:" -ForegroundColor White
    Show-Table $entries
    $confirm = Read-Host "Kill ALL $($entries.Count) process(es)? [y/N]"
    if ($confirm -match '^[yY]$') {
        foreach ($t in $entries) { Kill-ByPID $t.PID }
    } else {
        Write-Host "Aborted." -ForegroundColor Yellow
    }
    exit 0
}