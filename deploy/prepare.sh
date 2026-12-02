#!/bin/sh
# Prepares an Ubuntu or Debian server for the deployment, setup.ps1 runs it as root.
# Safe to run again. It never replaces an installed Docker and never turns the firewall on,
# so other services on the machine, such as AmneziaVPN, keep working.
#   sh prepare.sh <http|https> <address> <1 to replace a saved address, otherwise 0> <HTTPS port>
# The HTTPS port is a second one besides 443: 0 keeps the saved value, 443 removes it.
set -eu

cd "$(dirname "$0")"

fail() {
    echo "prepare: $*" >&2
    exit 1
}

[ $# -eq 4 ] || fail "usage: sh prepare.sh <http|https> <address> <0|1> <port>"
mode=$1
address=$2
force=$3
requested=$4
case $mode in
    http) ports="80" ;;
    https) ports="80 443" ;;
    *) fail "unknown mode '$mode'" ;;
esac
case $address in
    *[!A-Za-z0-9.-]* | -* | '') fail "unexpected characters in address '$address'" ;;
esac
case $requested in
    *[!0-9]* | '') fail "unexpected HTTPS port '$requested'" ;;
    22 | 80) fail "port $requested cannot be the HTTPS port" ;;
esac

[ "$(id -u)" -eq 0 ] || fail "run as root"

install_docker() {
    # shellcheck source=/dev/null
    . /etc/os-release
    case $ID in
        ubuntu | debian) ;;
        *) fail "install Docker by hand, this system is '$ID'" ;;
    esac
    export DEBIAN_FRONTEND=noninteractive
    apt-get update
    apt-get install -y ca-certificates curl
    install -m 0755 -d /etc/apt/keyrings
    curl -fsSL "https://download.docker.com/linux/$ID/gpg" -o /etc/apt/keyrings/docker.asc
    echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/$ID $VERSION_CODENAME stable" \
        > /etc/apt/sources.list.d/docker.list
    apt-get update
    apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
}

if ! command -v docker > /dev/null 2>&1; then
    echo "prepare: installing Docker"
    install_docker
fi
docker version > /dev/null || fail "Docker does not answer"
# Replacing an installed Docker restarts every container, so that is left to the owner
for plugin in compose buildx; do
    docker "$plugin" version > /dev/null 2>&1 ||
        fail "Docker has no '$plugin' plugin, install it by hand (docs/deploy.md)"
done

extra=$requested
if [ "$extra" = 0 ] && [ -f .env ]; then
    extra=$(sed -n 's/^HTTPS_PORT=//p' .env | tail -n 1 | tr -d '')
fi
case $extra in
    0 | 443 | *[!0-9]*) extra= ;;
esac
if [ "$mode" != https ]; then extra=; fi
ports="$ports${extra:+ $extra}"

# A port held by our own containers is fine, the deployment replaces them
for port in $ports; do
    [ -n "$(ss -Hltn "sport = :$port")" ] || continue
    [ -n "$(docker ps -q --filter label=com.docker.compose.project=thetome --filter "publish=$port")" ] ||
        fail "port $port is busy, see: ss -ltnp. A container started by hand is removed with: docker rm -f thetome"
done

if command -v ufw > /dev/null 2>&1 && ufw status | grep -q '^Status: active'; then
    ufw allow 80/tcp > /dev/null
    if [ "$mode" = https ]; then ufw allow 443 > /dev/null; fi
    if [ -n "$extra" ]; then ufw allow "$extra/tcp" > /dev/null; fi
    echo "prepare: ufw allows ports $ports"
fi

[ -f .env ] || (umask 077 && : > .env)
if [ "$requested" != 0 ]; then
    sed -i '/^HTTPS_PORT=/d' .env
    if [ "$requested" != 443 ]; then
        if [ -n "$(tail -c 1 .env)" ]; then echo >> .env; fi
        echo "HTTPS_PORT=$requested" >> .env
    fi
fi
saved=$(sed -n 's/^DOMAIN=//p' .env | tail -n 1 | tr -d '\r')

# A saved domain of your own stays. An IP or a name made of one follows the server's current address.
replace=$force
case $saved in
    '' | *.sslip.io) replace=1 ;;
    *[!0-9.]*) ;;
    *) replace=1 ;;
esac

if [ "$replace" = 1 ]; then
    if grep -q '^DOMAIN=' .env; then
        sed -i "s|^DOMAIN=.*|DOMAIN=$address|" .env
    else
        if [ -n "$(tail -c 1 .env)" ]; then echo >> .env; fi
        echo "DOMAIN=$address" >> .env
    fi
    saved=$address
fi
echo "prepare: the server is ready, address $saved"
