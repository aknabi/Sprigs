# Go development relay

**Start with [managed relay operations](OPERATIONS.md)** for Android, Apple and the connected browser. This independent Go module supports TLS, per-device membership, multiple enrollment methods, an operator console and temporary encrypted media. Keep it private and use synthetic data. Follow the [0.4 build instructions](../docs/FOUNDATION.md) to include the optional browser engine. Use a new directory for the SQLite relay.

## Docker setup wizard

For a private managed installation, use the [Compose and Droplet guide](../deploy/DEPLOY.md). From a checkout run `cd deploy`, `bash sprigs start` and `bash sprigs token`. Unlock http://127.0.0.1:8791/admin. Use `bash sprigs start --https` on a fresh dedicated public host with DNS and direct TCP 443. The development images further down use a different entry point and ports.

## Android invitation mode

From the repository root use `scripts/mobile-relay.sh` to build and start a private service on 127.0.0.1 port 8789. This opts into `-managed -registration open,trusted` and uses its own operator credential and data directory. It supports the [connected app protocol](../protocol/MOBILE.md). See the [Android setup](../docs/ENGINEERING.md#android) for device forwarding. Keep the service on loopback. The standalone defaults below apply without invitation mode.

## Local process for legacy protocol diagnostics

From this directory with Go 1.26 or newer run

```sh
go test -race ./...
go vet ./...
export RELAY_ADMIN="$(python3 -c 'import secrets; print(secrets.token_hex(32))')"
go run . -listen 127.0.0.1:8787 -data ./data
```

From another process with the same environment use `python3 ../protocol/check.py`. Use a throwaway token per test and never paste credentials into source or issue logs. From the project root, `bash scripts/relay-build.sh` writes static builds to build/bin for Linux amd64, ARMv7 and arm64 plus Intel and Apple Silicon macOS. ARMv7 is not a universal build for older ARMv6 boards.

## Local container

Use the [Rust and WebAssembly toolchain](../docs/FOUNDATION.md#build-from-a-checkout) to include MLS in the connected web client. The release script builds it automatically. For a direct Docker build, run `bash scripts/build-engine.sh` first. A Go-only build without generated assets offers compatibility groups. For a build from Go source, run `docker build -t local-messaging-relay:dev relay` from the repository root with a compatible Go base image. The verified offline image path uses the prebuilt Linux binary.

```sh
bash scripts/relay-build.sh
mkdir -p build/docker/data
cp build/bin/relay-linux-amd64 build/docker/relay
cp relay/Dockerfile.binary build/docker/Dockerfile
cp relay/ui/legal/credits.txt build/docker/credits.txt
cat /usr/share/ca-certificates/mozilla/*.crt > build/docker/ca-certificates.crt
docker build --network=none -t local-messaging-relay:dev build/docker
bash scripts/container-smoke.sh
```

Use a dedicated build context containing only the binary, Dockerfile and empty data folder. For ARM64 Docker, substitute its binary and build for linux/arm64. The smoke script creates a disposable volume, uses a random administrative token, publishes a loopback-only port and stops the container after the probe. For a longer local test, export RELAY_ADMIN and run

```sh
docker run --rm -e RELAY_ADMIN -p 127.0.0.1:8787:8787 -v dev-spool:/data local-messaging-relay:dev
```

The service runs as UID 65532. Ensure the volume is writable by that user. The included image archive, if provided, loads with `docker load -i relay-linux-amd64-image.tar.gz`. It targets Linux amd64 only.

## Legacy diagnostic limits

A single process owns a directory. It commits mailboxes in mail.sqlite with WAL, hashes credentials and expires envelopes after seven days. It writes every change to disk. The queue holds 32 slots with 32 records each including acknowledged retry markers. There is no slot creation retry recovery. Lost tokens require administrative cleanup. These intentionally low limits are unsuitable for production traffic or flash devices. A restart is not a tested power-loss guarantee.

For a Pi, Mac mini, GCP or DigitalOcean deployment, first meet the [security gates](../docs/SECURITY.md). Use a transactional queue, TLS, restricted management access, encrypted storage, monitored resource limits and a tested backup/restore policy. Provision separate private endpoints and credentials for Work. Do not copy work traffic to Personal during failover. Multiple nodes must share consistent queue and revocation state.

## Paired client test

From the repository root, run `bash scripts/relay-lab.sh demo` with Go 1.26+ and Python 3. It starts its own disposable relay on loopback, prints two secret setup strings to your local terminal and waits for Return. Stop any previous instance on port 8787 first. See [device setup](../docs/ENGINEERING.md#two-device-relay-test) and the [encrypted test format](../protocol/PAIR.md). Do not use real conversations.
