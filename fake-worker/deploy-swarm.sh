#!/bin/bash

# Usage: deploy-swarm.sh <worker-count> <first-port> [skip-port]

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" &>/dev/null && pwd)"

if [[ -z "${JAVA_HOME}" ]]; then
    echo "JAVA_HOME is not defined. Exiting..."
    exit 1
fi

cd "$DIR" || {
    echo "Redirection fails!"
    exit 1
}

COUNT=$1
FIRST_PORT=$2
SKIP_PORT=${3:-}
JAR="$DIR/target/fakeworker-1.0-SNAPSHOT.jar"
STARTUP_TIMEOUT_SECONDS="${FAKE_WORKER_STARTUP_TIMEOUT_SECONDS:-30}"

TMP_DIR=/tmp/fake-workers

if [[ -z "${COUNT}" ]]; then
    echo "Worker count is not provided. Exiting..."
    exit 1
fi

if [[ -z "${FIRST_PORT}" ]]; then
    echo "First port to use is not provided. Exiting..."
    exit 1
fi

if [[ ! -f "$JAR" ]]; then
    echo "Fake worker JAR is missing: $JAR" >&2
    echo "Build it with: bash $DIR/build.sh" >&2
    exit 1
fi

if ! command -v lsof >/dev/null 2>&1; then
    echo "'lsof' is required to verify fake-worker startup." >&2
    exit 1
fi

bash "$DIR/cleanup-swarm.sh"
rm -rf "$TMP_DIR"
mkdir -p "$TMP_DIR"

for port in $( seq $FIRST_PORT $(( $FIRST_PORT + $COUNT - 1 )) ); do
    if [[ "$port" = "$SKIP_PORT" ]]; then
        continue
    fi
    mkdir "$TMP_DIR/$port"
    "$JAVA_HOME/bin/java" -cp "$JAR" org.fakeworker.server.Server "$port" &> "$TMP_DIR/$port/worker.log" &
    echo $! > "$TMP_DIR/$port/worker.pid"
done

LAST_PORT=$((FIRST_PORT + COUNT - 1))
deadline=$((SECONDS + STARTUP_TIMEOUT_SECONDS))
while true; do
    declare -A listening_pids=()
    mapfile -t listener_pids < <(lsof -t -nP -iTCP:"$FIRST_PORT-$LAST_PORT" -sTCP:LISTEN)
    for pid in "${listener_pids[@]}"; do
        listening_pids["$pid"]=1
    done

    missing_port=
    for port in $(seq "$FIRST_PORT" "$LAST_PORT"); do
        if [[ "$port" = "$SKIP_PORT" ]]; then
            continue
        fi
        pid="$(<"$TMP_DIR/$port/worker.pid")"
        if ! kill -0 "$pid" 2>/dev/null; then
            missing_port="$port"
            break
        fi
        if [[ -z "${listening_pids[$pid]:-}" ]]; then
            missing_port="$port"
            break
        fi
    done

    if [[ -z "$missing_port" ]]; then
        break
    fi
    if (( SECONDS >= deadline )); then
        echo "Fake worker on port $missing_port did not start." >&2
        echo "See $TMP_DIR/$missing_port/worker.log for the startup error." >&2
        bash "$DIR/cleanup-swarm.sh" || true
        exit 1
    fi
    sleep 0.1
done

FAKE_WORKER_COUNT=$COUNT
if [[ -n "$SKIP_PORT" ]]; then
    FAKE_WORKER_COUNT=$((COUNT - 1))
fi
echo "Started $FAKE_WORKER_COUNT fake workers on ports $FIRST_PORT-$LAST_PORT."

# To see how many fake workers are running:
# sudo lsof -i -P -n | grep LISTEN | grep <username> | grep "TCP 127.0.0.1:30" | wc -l
