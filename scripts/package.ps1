$ErrorActionPreference = 'Stop'
& (Join-Path $PSScriptRoot 'build.ps1') '-DskipTests' 'clean' 'package'
exit $LASTEXITCODE
