$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$pidFile = Join-Path $projectRoot 'app.pid'

if (-not (Test-Path $pidFile)) {
    Write-Host 'Application PID file not found. Application may already be stopped.'
    exit 0
}

$processId = [int](Get-Content $pidFile -Raw).Trim()
$process = Get-Process -Id $processId -ErrorAction SilentlyContinue
if ($process) {
    Stop-Process -Id $processId -Force
    Write-Host "Application stopped. PID: $processId"
}
else {
    Write-Host "Application process not found. PID: $processId"
}

Remove-Item $pidFile -Force
