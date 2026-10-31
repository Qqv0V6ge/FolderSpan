#!/bin/bash
set -euo pipefail
rpcbind -f -w &
rpc_pid=$!
python3 -m http.server 8080 --bind 0.0.0.0 --directory /fixtures &
http_pid=$!
ganesha.nfsd -F -f /etc/ganesha/ganesha.conf -L STDOUT &
nfs_pid=$!
cleanup() {
    kill -TERM "$nfs_pid" "$http_pid" "$rpc_pid" 2>/dev/null || true
    wait "$nfs_pid" "$http_pid" "$rpc_pid" 2>/dev/null || true
}
trap cleanup EXIT
trap 'exit 0' INT TERM
wait -n "$nfs_pid" "$http_pid" "$rpc_pid"
