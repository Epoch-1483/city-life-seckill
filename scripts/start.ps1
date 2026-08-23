$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$jar = Get-ChildItem (Join-Path $projectRoot 'target') -Filter '*.jar' -File |
    Where-Object { $_.Name -notmatch '^original-' } |
    Sort-Object LastWriteTime -Descending |
    Select-Object -First 1

if (-not $jar) {
    Write-Host 'Executable JAR not found. Packaging the project first...'
    & (Join-Path $PSScriptRoot 'package.ps1')
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    $jar = Get-ChildItem (Join-Path $projectRoot 'target') -Filter '*.jar' -File |
        Where-Object { $_.Name -notmatch '^original-' } |
        Sort-Object LastWriteTime -Descending |
        Select-Object -First 1
}

$javaHome = if ($env:PROJECT_JAVA_HOME) { $env:PROJECT_JAVA_HOME } else { 'D:\Study\Java\utils\jdk-21' }
$java = Join-Path $javaHome 'bin\java.exe'
$env:JAVA_HOME = $javaHome
$pidFile = Join-Path $projectRoot 'app.pid'
$logFile = Join-Path $projectRoot 'logs\application.log'
$errorLogFile = Join-Path $projectRoot 'logs\application-error.log'

if (-not (Test-Path $java)) { throw "Java executable not found: $java" }
if (Test-Path $pidFile) {
    $existingPid = [int](Get-Content $pidFile -Raw).Trim()
    if (Get-Process -Id $existingPid -ErrorAction SilentlyContinue) {
        throw "Application is already running. PID: $existingPid"
    }
    Remove-Item $pidFile -Force
}

New-Item -ItemType Directory -Force -Path (Split-Path $logFile) | Out-Null
$process = Start-Process -FilePath $java -ArgumentList @('-jar', $jar.FullName) -WorkingDirectory $projectRoot -RedirectStandardOutput $logFile -RedirectStandardError $errorLogFile -PassThru
$process.Id | Set-Content -Path $pidFile -Encoding ascii
Start-Sleep -Seconds 3
if ($process.HasExited) {
    Remove-Item $pidFile -Force -ErrorAction SilentlyContinue
    throw "Application exited during startup. Check logs: $logFile and $errorLogFile"
}
Write-Host "Application started. PID: $($process.Id)"
Write-Host "Log file: $logFile"
