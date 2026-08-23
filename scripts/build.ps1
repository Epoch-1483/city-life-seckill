$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$mavenHome = if ($env:MAVEN_HOME) { $env:MAVEN_HOME } else { 'D:\Workspace\DevTools\utils\Maven\apache-maven-3.9.14' }
$javaHome = if ($env:PROJECT_JAVA_HOME) { $env:PROJECT_JAVA_HOME } else { 'D:\Study\Java\utils\jdk-21' }
$settingsFile = if ($env:MAVEN_SETTINGS) { $env:MAVEN_SETTINGS } else { Join-Path $mavenHome 'conf\settings.xml' }
$repository = if ($env:MAVEN_REPO_LOCAL) { $env:MAVEN_REPO_LOCAL } else { Join-Path $mavenHome 'mvn_repo' }
$maven = Join-Path $mavenHome 'bin\mvn.cmd'

if (-not (Test-Path $maven)) { throw "Maven executable not found: $maven" }
if (-not (Test-Path (Join-Path $javaHome 'bin\java.exe'))) { throw "Java executable not found: $javaHome" }

$env:JAVA_HOME = $javaHome
$env:Path = (Join-Path $javaHome 'bin') + [System.IO.Path]::PathSeparator + $env:Path
$utf8 = [System.Text.UTF8Encoding]::new($false)
[Console]::InputEncoding = $utf8
[Console]::OutputEncoding = $utf8
$global:OutputEncoding = $utf8
$env:LANG = 'en_US.UTF-8'
$env:LC_ALL = 'en_US.UTF-8'
$jvmEncodingOptions = '-Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8 -Duser.language=en -Duser.country=US'
$env:JAVA_TOOL_OPTIONS = $jvmEncodingOptions
$env:MAVEN_OPTS = (($env:MAVEN_OPTS, $jvmEncodingOptions) -join ' ').Trim()
$arguments = @('-s', $settingsFile, "-Dmaven.repo.local=$repository") + $args

Push-Location $projectRoot
try {
    & $maven @arguments
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
finally {
    Pop-Location
}
