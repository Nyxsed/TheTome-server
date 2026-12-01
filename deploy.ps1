#Requires -Version 7
<#
.SYNOPSIS
    Deploys the server to a VPS without CI.
.DESCRIPTION
    Builds the JAR on this PC, copies it with the deployment files over SSH, builds a small image
    on the VPS and switches to it with release.sh. Docker is needed on the VPS only.
    The first run needs a prepared server, see docs/deploy.md.
.EXAMPLE
    pwsh -File deploy.ps1 -Server deploy@example.com
.EXAMPLE
    pwsh -File deploy.ps1 -Server deploy@example.com -DryRun
#>
param(
    # user@host, or a host alias from ~/.ssh/config
    [Parameter(Mandatory)]
    [ValidatePattern('^[A-Za-z0-9_][A-Za-z0-9._@-]*$')]
    [string]$Server,

    # 0 means the default port or the one from ~/.ssh/config
    [ValidateRange(0, 65535)]
    [int]$Port = 0,

    # Folder of the deployment on the VPS, without spaces and without ~
    [ValidatePattern('^[A-Za-z0-9._/][A-Za-z0-9._/-]*$')]
    [string]$RemotePath = '/opt/thetome',

    [switch]$SkipTests,

    # Plain HTTP on port 80 without Caddy, see docker-compose.http.yml
    [switch]$Http,

    # Only prints the commands, nothing is built or sent
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$RemotePath = $RemotePath.TrimEnd('/')

function Invoke-Step([string]$Command, [string[]]$Arguments) {
    Write-Host "> $Command $($Arguments -join ' ')" -ForegroundColor DarkGray
    if ($DryRun) { return }
    & $Command @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "'$Command' failed with exit code $LASTEXITCODE"
    }
}

foreach ($tool in 'ssh', 'scp', 'git') {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) {
        throw "'$tool' is not found in PATH"
    }
}

# ssh and scp spell the port option differently
$sshOptions = @()
$scpOptions = @()
if ($Port -ne 0) {
    $sshOptions = @('-p', "$Port")
    $scpOptions = @('-P', "$Port")
}

# The tag tells which sources are running: time, commit, and a mark for uncommitted changes
$commit = git -C $root rev-parse --short HEAD
if ($LASTEXITCODE -ne 0) { throw 'cannot read the current git commit' }
$changes = git -C $root status --porcelain -- src gradle build.gradle.kts settings.gradle.kts gradle.properties
$suffix = $changes ? '-dirty' : ''
$image = "thetome-server:local-$(Get-Date -Format 'yyyyMMdd-HHmmss')-$commit$suffix"

Write-Host "Building $image" -ForegroundColor Cyan
$gradle = Join-Path $root ($IsWindows ? 'gradlew.bat' : 'gradlew')
$tasks = $SkipTests ? @('buildFatJar') : @('test', 'buildFatJar')
Invoke-Step $gradle (@('-p', $root) + $tasks)

$jar = Join-Path $root 'build/libs/thetome-server.jar'
if (-not $DryRun -and -not (Test-Path $jar)) { throw "the build produced no $jar" }

Write-Host "Copying to ${Server}:$RemotePath" -ForegroundColor Cyan
# build/ on the VPS is the Docker context: only the Dockerfile and the JAR
Invoke-Step 'ssh' ($sshOptions + @($Server, "mkdir -p '$RemotePath/build'"))
Invoke-Step 'scp' ($scpOptions + @($jar, (Join-Path $root 'Dockerfile'), "${Server}:$RemotePath/build/"))
$files = 'Caddyfile', '.env.example', 'deploy/release.sh' |
    ForEach-Object { Join-Path $root $_ }
Invoke-Step 'scp' ($scpOptions + $files + @("${Server}:$RemotePath/"))
# On the server the chosen setup is always named docker-compose.yml
$compose = Join-Path $root ($Http ? 'docker-compose.http.yml' : 'docker-compose.yml')
Invoke-Step 'scp' ($scpOptions + @($compose, "${Server}:$RemotePath/docker-compose.yml"))

Write-Host 'Building the image and restarting on the server' -ForegroundColor Cyan
$remote = "cd '$RemotePath' && docker build --build-arg JAR_FROM=prebuilt -t '$image' build && sh release.sh '$image'"
Invoke-Step 'ssh' ($sshOptions + @($Server, $remote))

if ($DryRun) {
    Write-Host 'Dry run: nothing was built or sent' -ForegroundColor Yellow
} else {
    Write-Host "Done: $image" -ForegroundColor Green
}
