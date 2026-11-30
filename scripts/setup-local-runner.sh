#!/usr/bin/env bash
# Sets up a self-hosted GitHub Actions runner for Notae on this Linux machine (docs/android-release.md,
# "Local runner"). It runs as its own user, `notae-runner`, with no sudo and its home in /opt/notae-runner (outside
# /home, so SELinux lets systemd start it), with its own rustup and Android SDK. CI and release jobs for pushes to
# main and for tags run here while the repository variable LOCAL_RUNNER is `on`; pull requests never do.
#
#   sudo scripts/setup-local-runner.sh "$(gh api -X POST repos/eRgo35/notae/actions/runners/registration-token --jq .token)"
#
# Run it again to update; `sudo scripts/setup-local-runner.sh --remove "<removal token>"` takes the runner away
# (token: gh api -X POST repos/eRgo35/notae/actions/runners/remove-token --jq .token).
set -euo pipefail

user=notae-runner
home=/opt/notae-runner
runner_version=2.338.2
repo=https://github.com/eRgo35/notae

[ "$(id -u)" = 0 ] || { echo "run it with sudo" >&2; exit 1; }
as_runner() { runuser -u "$user" -- env HOME="$home" bash -c "$1"; }

if [ "${1:-}" = "--remove" ]; then
    token=${2:?the removal token}
    cd "$home/actions-runner"
    ./svc.sh stop || true
    ./svc.sh uninstall || true
    as_runner "cd '$home/actions-runner' && ./config.sh remove --token '$token'"
    userdel "$user"
    rm -rf "$home"
    exit 0
fi
token=${1:?usage: sudo $0 <registration token>}

# The machine's own Android command-line tools, copied once; the workflows install the platform, build tools and NDK.
sdk_from=${SDK_FROM:-/home/${SUDO_USER:?run it with sudo from your account}/Android/Sdk/cmdline-tools/latest}
[ -d "$sdk_from" ] || { echo "no Android command-line tools at $sdk_from (set SDK_FROM)" >&2; exit 1; }

id "$user" >/dev/null 2>&1 || useradd --system --create-home --home-dir "$home" --shell /bin/bash "$user"

# rustup only: each checkout's rust-toolchain.toml picks the toolchain. $HOME expands in the runner's shell.
# shellcheck disable=SC2016
as_runner 'command -v "$HOME/.cargo/bin/rustup" >/dev/null || curl -sSf https://sh.rustup.rs | sh -s -- -y --no-modify-path --default-toolchain none --profile minimal'

if [ ! -d "$home/android-sdk/cmdline-tools/latest" ]; then
    install -d -o "$user" -g "$user" "$home/android-sdk/cmdline-tools"
    cp -a "$sdk_from" "$home/android-sdk/cmdline-tools/latest"
    chown -R "$user:$user" "$home/android-sdk"
fi

as_runner "mkdir -p '$home/actions-runner' && cd '$home/actions-runner' && { [ -f config.sh ] || curl -sSL 'https://github.com/actions/runner/releases/download/v$runner_version/actions-runner-linux-x64-$runner_version.tar.gz' | tar xz; }"
as_runner "cd '$home/actions-runner' && ./config.sh --unattended --replace --url '$repo' --token '$token' --name '$(hostname -s)-notae' --labels notae"

# What the jobs see: the runner's own Rust and Android SDK, never the maintainer's.
# CARGO_TARGET_DIR outside the checkout, which actions/checkout cleans, so Rust builds stay warm between runs.
printf 'ANDROID_HOME=%s\nANDROID_SDK_ROOT=%s\nCARGO_TARGET_DIR=%s\nLANG=C.UTF-8\n' "$home/android-sdk" "$home/android-sdk" "$home/target" > "$home/actions-runner/.env"
printf '%s\n' "$home/.cargo/bin:/usr/local/bin:/usr/bin:/bin" > "$home/actions-runner/.path"
chown "$user:$user" "$home/actions-runner/.env" "$home/actions-runner/.path"

cd "$home/actions-runner"
# svc.sh writes .service when it installs the unit; a second run only restarts it.
if [ -f .service ]; then ./svc.sh stop || true; else ./svc.sh install "$user"; fi
./svc.sh start
echo "Runner '$(hostname -s)-notae' is up. Turn it on for main and tags with: gh variable set LOCAL_RUNNER --body on"
