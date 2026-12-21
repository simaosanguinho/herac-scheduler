#!/bin/bash

# Usage: cleanup-swarm.sh

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" &>/dev/null && pwd)"


TMP_DIR=/tmp/fake-workers

if [[ -d "$TMP_DIR" ]]; then
    pids=()
    for pid_file in "$TMP_DIR"/*/*.pid; do
        [[ -f "$pid_file" ]] || continue
        pid="$(<"$pid_file")"
        pids+=("$pid")
        kill "$pid" 2>/dev/null || true
    done

    for _ in {1..20}; do
        running=0
        for pid in "${pids[@]}"; do
            if kill -0 "$pid" 2>/dev/null; then
                running=1
                break
            fi
        done
        (( running == 0 )) && break
        sleep 0.1
    done

    for pid in "${pids[@]}"; do
        kill -9 "$pid" 2>/dev/null || true
    done
fi

# kill $(sudo lsof -i -P -n | grep LISTEN | grep sergiyivan | grep "TCP \*:30" | awk '{print $2}')
