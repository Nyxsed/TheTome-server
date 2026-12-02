#!/bin/sh
# Switches the VPS to one server image and rolls back if it does not become healthy.
# Lives next to docker-compose.yml, both GitHub Actions and deploy.ps1 run it.
#   sh release.sh <image:tag>
set -eu

cd "$(dirname "$0")"

fail() {
    echo "release: $*" >&2
    exit 1
}

# Reads a value from .env, which may have been edited on Windows
env_value() {
    sed -n "s/^$1=//p" .env | tail -n 1 | tr -d '\r'
}

set_image() {
    if grep -q '^SERVER_IMAGE=' .env; then
        sed -i "s|^SERVER_IMAGE=.*|SERVER_IMAGE=$1|" .env
    else
        # Do not glue the line to a last one that has no line break
        if [ -n "$(tail -c 1 .env)" ]; then echo >> .env; fi
        echo "SERVER_IMAGE=$1" >> .env
    fi
}

start() {
    docker compose up -d --remove-orphans --wait --wait-timeout 120
}

[ $# -eq 1 ] || fail "usage: sh release.sh <image:tag>"
image=$1
case $image in
    *[!A-Za-z0-9._/:-]* | -* | '') fail "unexpected characters in image name '$image'" ;;
    *:*) ;;
    *) fail "the image needs an explicit tag, got '$image'" ;;
esac

[ -f .env ] || fail "no .env in $(pwd), create it from .env.example (docs/deploy.md)"
[ -n "$(env_value DOMAIN)" ] || fail "DOMAIN is empty in .env"
# A variable left in the shell would win over .env
unset SERVER_IMAGE DOMAIN HTTPS_PORT

previous=$(env_value SERVER_IMAGE)

# Images made by deploy.ps1 exist only here. Others are pulled, and a rollback still works
# without registry access if the image is already on the machine.
case $image in
    thetome-server:*)
        docker image inspect "$image" > /dev/null 2>&1 || fail "there is no local image $image"
        ;;
    *)
        if ! docker pull "$image"; then
            docker image inspect "$image" > /dev/null 2>&1 || fail "cannot pull $image"
            echo "release: pull failed, using the copy already on this machine" >&2
        fi
        ;;
esac

set_image "$image"

if start; then
    # Caddy does not notice by itself that its mounted config has changed. Right after
    # its start it may not accept commands yet, hence the retries.
    # The plain HTTP setup (docker-compose.http.yml) has no Caddy.
    if docker compose config --services | grep -qx caddy; then
        attempt=1
        until docker compose exec -T caddy caddy reload --config /etc/caddy/Caddyfile; do
            [ "$attempt" -lt 5 ] || fail "$image is running, but Caddy did not load the Caddyfile"
            attempt=$((attempt + 1))
            sleep 2
        done
    fi
    echo "$(date -u '+%Y-%m-%dT%H:%M:%SZ') $image" >> releases.log
    echo "release: $image is running"
    exit 0
fi

echo "release: $image did not become healthy, last log lines:" >&2
docker compose logs --tail 50 server >&2 || true

if [ -n "$previous" ] && [ "$previous" != "$image" ]; then
    echo "release: rolling back to $previous" >&2
    set_image "$previous"
    start || fail "the rollback to $previous failed too"
    fail "$image was not deployed, $previous is running again"
fi
fail "$image was not deployed and there is no previous version to return to"
