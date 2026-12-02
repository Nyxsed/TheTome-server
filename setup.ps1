#Requires -Version 7
<#
.SYNOPSIS
    Installs or updates the server on a VPS with one command.
.DESCRIPTION
    Adds your SSH key if the server does not accept it yet, prepares the server
    (deploy/prepare.sh), runs deploy.ps1 and checks /health. Safe to run again.
    Needs root on an Ubuntu or Debian server. Other containers, such as AmneziaVPN, stay as they are.
.EXAMPLE
    pwsh -File setup.ps1 -Server root@203.0.113.10
    HTTPS on https://203-0-113-10.sslip.io, no domain needed.
.EXAMPLE
    pwsh -File setup.ps1 -Server root@203.0.113.10 -HttpsPort 8443
    HTTPS on port 8443, for networks where 443 does not get through.
.EXAMPLE
    pwsh -File setup.ps1 -Server root@203.0.113.10 -Http
    Plain http://203.0.113.10, only the debug build of the app can use it.
#>
param(
    # root@host, or a host alias from ~/.ssh/config
    [Parameter(Mandatory)]
    [ValidatePattern('^[A-Za-z0-9_][A-Za-z0-9._@-]*$')]
    [string]$Server,

    # 0 means the default port or the one from ~/.ssh/config
    [ValidateRange(0, 65535)]
    [int]$Port = 0,

    # Second HTTPS port for players. 0 keeps the one saved on the server, 443 goes back to the usual one
    [ValidateRange(0, 65535)]
    [int]$HttpsPort = 0,

    # Plain HTTP on port 80 instead of HTTPS
    [switch]$Http,

    # Your own domain, or the server's public IPv4 if it cannot be told from -Server
    [ValidatePattern('^([A-Za-z0-9][A-Za-z0-9.-]*)?$')]
    [string]$Address = '',

    [ValidatePattern('^[A-Za-z0-9._/][A-Za-z0-9._/-]*$')]
    [string]$RemotePath = '/opt/thetome',

    # Runs the tests before building, they are skipped by default
    [switch]$Test,

    # Only prints the commands, nothing is built or sent
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$RemotePath = $RemotePath.TrimEnd('/')
$ipv4 = '^(\d{1,3}\.){3}\d{1,3}$'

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

if ($Http -and $HttpsPort -ne 0) { throw '-HttpsPort works with HTTPS only, remove -Http' }
if ($HttpsPort -in 22, 80) { throw "port $HttpsPort cannot be the HTTPS port" }

$sshOptions = @()
$scpOptions = @()
if ($Port -ne 0) {
    $sshOptions = @('-p', "$Port")
    $scpOptions = @('-P', "$Port")
}

# The address players open. Without -Address it comes from the host ssh connects to.
$target = $Address
if (-not $target) {
    $hostLine = ssh @sshOptions -G $Server | Where-Object { $_ -like 'hostname *' } | Select-Object -First 1
    if (-not $hostLine) { throw "ssh cannot tell the host name of $Server" }
    $hostName = $hostLine.Substring('hostname '.Length)
    if ($hostName -match $ipv4) {
        $target = $hostName
    } else {
        $found = [System.Net.Dns]::GetHostAddresses($hostName) |
            Where-Object AddressFamily -EQ 'InterNetwork' | Select-Object -First 1
        if (-not $found) { throw "no IPv4 address for $hostName, pass -Address" }
        $target = $found.IPAddressToString
    }
}
if (-not $Http -and $target -match $ipv4) {
    if ($target -match '^(10|127|192\.168|172\.(1[6-9]|2\d|3[01]))\.') {
        throw "$target is a private address, HTTPS needs a public one: pass -Address, or use -Http"
    }
    # A free name that resolves to the address inside it, so Caddy can get a certificate
    $target = "$($target.Replace('.', '-')).sslip.io"
}

# Without a key ssh would ask for the password at every step
Write-Host "Checking SSH access to $Server" -ForegroundColor Cyan
$keyWorks = $true
if (-not $DryRun) {
    ssh @sshOptions -o BatchMode=yes -o ConnectTimeout=15 $Server true 2>$null
    $keyWorks = $LASTEXITCODE -eq 0
}
if (-not $keyWorks) {
    $keyFile = Join-Path $HOME '.ssh/id_ed25519.pub'
    if (-not (Test-Path $keyFile)) {
        $privateKey = Join-Path $HOME '.ssh/id_ed25519'
        if (Test-Path $privateKey) { throw "there is $privateKey but no $keyFile, restore it with: ssh-keygen -y" }
        Write-Host 'Creating an SSH key. A passphrase is optional, press Enter twice to go without' -ForegroundColor Cyan
        New-Item -ItemType Directory -Force (Split-Path $privateKey) | Out-Null
        Invoke-Step 'ssh-keygen' @('-t', 'ed25519', '-f', $privateKey)
    }
    $key = (Get-Content $keyFile -Raw).Trim()
    if ($key -notmatch '^ssh-ed25519 [A-Za-z0-9+/=]+( [^''"\r\n]*)?$') { throw "unexpected content of $keyFile" }
    Write-Host 'Adding your SSH key to the server, it may ask to trust the host and for the password' -ForegroundColor Cyan
    $addKey = "umask 077; mkdir -p ~/.ssh && touch ~/.ssh/authorized_keys && " +
        "{ grep -qxF '$key' ~/.ssh/authorized_keys || printf '\n%s\n' '$key' >> ~/.ssh/authorized_keys; }"
    Invoke-Step 'ssh' ($sshOptions + @($Server, $addKey))
}

Write-Host 'Preparing the server' -ForegroundColor Cyan
$mode = $Http ? 'http' : 'https'
# An address given by hand replaces the one saved on the server, a derived one does not replace a domain
$force = $Address ? '1' : '0'
Invoke-Step 'ssh' ($sshOptions + @($Server, "mkdir -p '$RemotePath'"))
Invoke-Step 'scp' ($scpOptions + @((Join-Path $root 'deploy/prepare.sh'), "${Server}:$RemotePath/"))
Invoke-Step 'ssh' ($sshOptions + @($Server, "sh '$RemotePath/prepare.sh' $mode '$target' $force $HttpsPort"))

$deploy = @{
    Server     = $Server
    Port       = $Port
    RemotePath = $RemotePath
    Http       = $Http
    SkipTests  = -not $Test
    DryRun     = $DryRun
}
& (Join-Path $root 'deploy.ps1') @deploy

if ($DryRun) { return }

# The server may keep an own domain from .env, so the address is read back
$domain = ssh @sshOptions $Server "sed -n 's/^DOMAIN=//p' '$RemotePath/.env' | tail -n 1"
if ($LASTEXITCODE -ne 0 -or -not $domain) { throw 'cannot read DOMAIN from .env on the server' }
$url = "${mode}://$($domain.Trim())"
if (-not $Http) {
    $savedPort = ssh @sshOptions $Server "sed -n 's/^HTTPS_PORT=//p' '$RemotePath/.env' | tail -n 1"
    if ($LASTEXITCODE -ne 0) { throw 'cannot read .env on the server' }
    if ($savedPort) { $url += ":$($savedPort.Trim())" }
}

Write-Host "Checking $url/health" -ForegroundColor Cyan
# The first HTTPS certificate takes up to a minute
for ($attempt = 1; $attempt -le 20; $attempt++) {
    try {
        $health = Invoke-RestMethod "$url/health" -TimeoutSec 5
        if ($health.status -eq 'ok') {
            Write-Host "Ready. Address for the app: $url" -ForegroundColor Green
            return
        }
    } catch {
        Write-Verbose $_.Exception.Message
    }
    Start-Sleep -Seconds 5
}
$hint = $Http ? 'check the provider firewall for port 80' : "check the provider firewall for ports 80, 443 and the HTTPS port, and the log: cd $RemotePath && docker compose logs caddy"
throw "the server is running, but $url/health does not answer from this PC: $hint"
