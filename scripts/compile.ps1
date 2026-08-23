$ErrorActionPreference = 'Stop'
& (Join-Path $PSScriptRoot 'build.ps1') '-DskipTests' 'compile'
exit $LASTEXITCODE
