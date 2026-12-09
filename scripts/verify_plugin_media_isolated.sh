#!/usr/bin/env bash
# Run the real Headless host, HTTPS fixture and browser on loopback in a private network namespace.
set -euo pipefail

script_dir=$(cd -- "$(dirname -- "$0")" && pwd)
if [[ ${1:-} != --inside-network ]]; then
    exec unshare --map-current-user --keep-caps --net bash "$0" --inside-network "$@"
fi
shift
ip link set lo up

display_dir=$(mktemp -d)
export DISPLAY=:$((20000 + $$ % 32000))
export XAUTHORITY="$display_dir/fixture.auth"
display_pid=''
cleanup() {
    if [[ -n $display_pid ]]; then
        kill "$display_pid" 2>/dev/null || true
        wait "$display_pid" 2>/dev/null || true
    fi
    rm -rf -- "$display_dir"
}
trap cleanup EXIT
touch "$XAUTHORITY"
mcookie | xargs -I TEST_COOKIE xauth -f "$XAUTHORITY" add "$DISPLAY" . TEST_COOKIE
Xwayland "$DISPLAY" -rootless -noreset -nolisten tcp -auth "$XAUTHORITY" -displayfd 3 \
    3>"$display_dir/number" >"$display_dir/log" 2>&1 &
display_pid=$!
for attempt in {1..50}; do
    [[ -s $display_dir/number ]] && break
    sleep 0.1
done
if [[ ! -s $display_dir/number ]]; then
    cat "$display_dir/log" >&2
    exit 1
fi
python3 "$script_dir/verify_plugin_media_browser.py" "$@"
