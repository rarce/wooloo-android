#!/usr/bin/env bash
# Run against a booted disposable Android emulator. Supply Linux binaries matching Docker's CPU.
set -euo pipefail
if [[ $# != 2 || ! -f "$1" || ! -f "$2" ]]; then
    echo "Usage: $0 /path/to/linux/hc /path/to/linux/herdr" >&2
    exit 2
fi
core_binary="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
tui_binary="$(cd "$(dirname "$2")" && pwd)/$(basename "$2")"
cd "$(dirname "$0")/.."
device=(-e)
if [[ -n "${ANDROID_SERIAL:-}" ]]; then device=(-s "$ANDROID_SERIAL"); fi
adb "${device[@]}" get-state >/dev/null
./gradlew assembleDebug assembleDebugAndroidTest
adb "${device[@]}" install -r app/build/outputs/apk/debug/app-debug.apk
adb "${device[@]}" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

fixture=$(docker run -d --rm -p 127.0.0.1::22 ubuntu:24.04 sleep infinity)
tunnel_pid=""
tunnel_log=""
fault_pid=""
cleanup() {
    if [[ -n "$fault_pid" ]]; then
        kill "$fault_pid" 2>/dev/null || true
        wait "$fault_pid" 2>/dev/null || true
    fi
    if [[ -n "$tunnel_pid" ]]; then kill "$tunnel_pid" 2>/dev/null || true; wait "$tunnel_pid" 2>/dev/null || true; fi
    if [[ -n "$tunnel_log" ]]; then rm -f "$tunnel_log"; fi
    docker stop -t 1 "$fixture" >/dev/null
}
trap cleanup EXIT
docker cp "$core_binary" "$fixture:/usr/local/bin/hc"
docker cp "$tui_binary" "$fixture:/usr/local/bin/herdr"
docker exec "$fixture" sh -ec '
    apt-get update -qq
    DEBIAN_FRONTEND=noninteractive apt-get install -y -qq openssh-server procps vim less >/dev/null
    install -d -m 755 /run/sshd
    chmod 755 /usr/local/bin/hc /usr/local/bin/herdr
    useradd -m -s /bin/bash tester
    /usr/sbin/sshd
    hc --version
    herdr --version
'
password=$(openssl rand -hex 16)
printf 'tester:%s\n' "$password" | docker exec -i "$fixture" chpasswd
fingerprint=$(docker exec "$fixture" ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub | awk '{print $2}')
port=$(docker port "$fixture" 22/tcp)
port=${port##*:}
report=$(mktemp)
trap 'rm -f "$report"; cleanup' EXIT

host=10.0.2.2
cloudflare=no
if [[ "${CORE_TEST_QUICK_TUNNEL:-0}" == 1 ]]; then
    tunnel_log=$(mktemp)
    cloudflared tunnel --no-autoupdate --url "ssh://127.0.0.1:$port" >"$tunnel_log" 2>&1 & tunnel_pid=$!
    for ((i=0; i<60; i++)); do
        if grep -q 'Registered tunnel connection' "$tunnel_log"; then break; fi
        kill -0 "$tunnel_pid" 2>/dev/null || break
        sleep 1
    done
    if ! grep -q 'Registered tunnel connection' "$tunnel_log"; then cat "$tunnel_log" >&2; exit 1; fi
    host=$(grep -Eo 'https://[a-z0-9-]+\.trycloudflare\.com' "$tunnel_log" | head -1)
    host=${host#https://}
    # Registration can precede public DNS and WebSocket availability.
    code=000
    ready=no
    for ((i=0; i<30; i++)); do
        # Probe the address visible to Android, which may use different DNS from the host.
        address=$(adb "${device[@]}" shell ping -c 1 -W 1 "$host" 2>/dev/null |
            sed -n 's/^PING .* (\([0-9.]*\)).*/\1/p' || true)
        if [[ -z "$address" ]]; then sleep 2; continue; fi
        code=$(curl -s --http1.1 --resolve "$host:443:$address" --max-time 4 -o /dev/null -w '%{http_code}' \
            -H 'Connection: Upgrade' -H 'Upgrade: websocket' -H 'Sec-WebSocket-Version: 13' \
            -H "Sec-WebSocket-Key: $(openssl rand -base64 16)" "https://$host/" || true)
        if [[ "$code" == 101 ]]; then ready=yes; break; fi
        sleep 2
    done
    if [[ "$ready" != yes ]]; then echo "Cloudflare WebSocket was unavailable (HTTP $code)" >&2; exit 1; fi
    cloudflare=yes
fi

# Faults only affect the throwaway container created above. Coordinate on a file created from the app.
fault() {
    local marker=$1 method=$2
    for ((i=0; i<100; i++)); do
        if docker exec "$fixture" test -f "/tmp/$marker"; then
            if [[ "$method" == reconnect* ]]; then
                docker exec "$fixture" pkill -u tester -x sshd
            else
                docker exec "$fixture" mv /usr/local/bin/hc /tmp/hc-offline
                sleep 10
                docker exec "$fixture" mv /tmp/hc-offline /usr/local/bin/hc
            fi
            return
        fi
        sleep 1
    done
    return 1
}

methods=(liveExitRequiresExplicitSelection coreChoiceFromSpaceOpensHostSession coreChoiceFromPaneOpensHostSession
        rotatedDisplayResizesLiveTerminal fullScreenProgramsAndFlowControl watchLeavesSecondViewerInControl emptySessionCreateSwitchSendAndExit cancelRetryAndChangeModeBothWays \
        burstOutputAndNextCommand recreationPreservesSelectedTerminalAndDraft \
        authenticationFailureCanBeRetried connectsWithDeviceGeneratedEd25519Key respectsAnotherViewersDraft \
        reconnectToLiveVim reconnectAfterSshInterruption recoversFromCoreReadFailureWhileSshStaysConnected)
if [[ -n "${CORE_TEST_CASES:-}" ]]; then read -ra methods <<<"$CORE_TEST_CASES"; fi
for method in "${methods[@]}"; do
    session="audit-$(openssl rand -hex 6)"
    extra=()
    fault_pid=""
    case "$method" in
        connectsWithDeviceGeneratedEd25519Key) extra=(-e coreFixtureAllowTestKey yes) ;;
        cancelRetryAndChangeModeBothWays)
            docker exec -d -u tester -w /home/tester "$fixture" herdr --session "$session" server ;;
        reconnectToLiveVim|reconnectAfterSshInterruption|recoversFromCoreReadFailureWhileSshStaysConnected)
            marker_arg=coreFixtureDropMarker
            [[ "$method" == reconnect* ]] || marker_arg=coreFixtureReadFailureMarker
            extra=(-e "$marker_arg" "$session")
            fault "$session" "$method" & fault_pid=$! ;;
    esac
    echo "Testing $method"
    adb "${device[@]}" shell am instrument -w -r \
        -e class "dev.herdroid.e2e.CoreAcceptanceTest#$method" \
        -e coreFixtureCloudflare "$cloudflare" -e coreFixtureHost "$host" -e coreFixturePort "$port" \
        -e coreFixtureUser tester -e coreFixturePassword "$password" \
        -e coreFixtureFingerprint "$fingerprint" -e coreFixtureSession "$session" \
        ${extra[@]+"${extra[@]}"} dev.herdroid.test/androidx.test.runner.AndroidJUnitRunner | tee "$report"
    if ! grep -q 'OK (1 test)' "$report" || grep -q 'INSTRUMENTATION_STATUS_CODE: -[234]' "$report"; then
        exit 1
    fi
    if [[ -n "$fault_pid" ]]; then wait "$fault_pid"; fault_pid=""; fi
done
