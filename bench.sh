#!/usr/bin/env bash
set -euo pipefail

project=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
command=${1:-help}
case "$command" in
    run|suite|verify) shift ;;
    *) command=--help; set -- ;;
esac
out="results/$command"
device=eth0
args=("$command")
while (($#)); do
    case "$1" in
        --out=*|--interface=*)
            set -- "${1%%=*}" "${1#*=}" "${@:2}"
            ;;
        --out|--interface)
            if [[ $# -lt 2 || -z "$2" || "$2" == --* ]]; then
                echo "$1 requires a value" >&2
                exit 2
            fi
            if [[ "$1" == --interface ]]; then
                device=$2
            elif [[ "$command" == verify ]]; then
                echo "--out applies to run or suite" >&2
                exit 2
            else
                out=$2
            fi
            shift 2
            ;;
        *)
            args+=("$1")
            shift
            ;;
    esac
done

build_jar() {
    if [[ -z "${JAVA_HOME:-}" && "$(uname -s)" == Darwin ]]; then
        if JAVA_HOME=$(/usr/libexec/java_home -F -v 25 2>/dev/null); then
            export JAVA_HOME
        elif command -v brew >/dev/null && formula=$(brew --prefix openjdk@25 2>/dev/null) &&
            [[ -x "$formula/libexec/openjdk.jdk/Contents/Home/bin/java" ]]; then
            export JAVA_HOME="$formula/libexec/openjdk.jdk/Contents/Home"
        else
            echo "JDK 25 was not found. Set JAVA_HOME to its installation directory." >&2
            exit 1
        fi
    fi
    "$project/gradlew" -p "$project" --no-daemon -q jar
    jar="$project/build/libs/distributed-system-1.0-SNAPSHOT.jar"
    nodes=$("${JAVA_HOME:+$JAVA_HOME/bin/}java" -jar "$jar" count "${args[@]}")
    # При запросе справки Picocli выводит текст вместо числа узлов.
    if [[ ! "$nodes" =~ ^[0-9]+$ ]]; then
        printf '%s\n' "$nodes"
        exit 0
    fi
}

prepare_image() {
    image=${UDP_BENCH_IMAGE:-eclipse-temurin:25-jre}
    if [[ -z "${UDP_BENCH_IMAGE:-}" ]] && ! docker image inspect "$image" >/dev/null 2>&1 &&
        docker image inspect distributed-system-temurin25:local >/dev/null 2>&1; then
        image=distributed-system-temurin25:local
    fi
    if ! docker image inspect "$image" >/dev/null 2>&1; then
        docker pull "$image"
    fi
}

prepare_output() {
    if [[ "$command" != verify ]]; then
        mkdir -p -- "$out"
        out=$(cd -- "$out" && pwd)
        if [[ -e "$out/raw" || -e "$out/runs.csv" || -e "$out/arrivals.csv" || -e "$out/traffic.csv" || -e "$out/environment.txt" ]]; then
            echo "Output already exists. Select a new --out directory: $out" >&2
            exit 1
        fi
        args+=(--out /output)
    fi
}

create_network() {
    for attempt in 1 2 3; do
        prefix="10.$((125 + RANDOM % 100))"
        if network=$(docker network create --driver bridge --opt com.docker.network.bridge.enable_ip_masquerade=false \
            --subnet "$prefix.0.0/22" "$session"); then
            break
        fi
    done
    [[ -n "$network" ]] || exit 1
    coordinator_ip="$prefix.0.2"
}

write_config() {
    cat <<'YAML'
networks:
  bench:
    external: true
    name: "${BENCH_NETWORK:?}"
services:
  init:
    extends:
      file: "${BENCH_TEMPLATE:?}"
      service: init
    networks:
      bench:
        ipv4_address: "${BENCH_COORDINATOR:?}"
    command:
YAML
    printf '      - "${BENCH_ARG_%s:?}"\n' "${!args[@]}"
    if [[ "$command" != verify ]]; then
        cat <<'YAML'
    volumes:
      - type: bind
        source: "${BENCH_OUTPUT:?}"
        target: /output
YAML
    fi
    local node offset
    for ((node = 0; node < nodes; node++)); do
        offset=$((node + 3))
        cat <<YAML
  node-$node:
    extends:
      file: "\${BENCH_TEMPLATE:?}"
      service: node
    depends_on: [init]
    command: ["--id", "$node"]
    networks:
      bench:
        ipv4_address: "$prefix.$((offset / 256)).$((offset % 256))"
YAML
    done
}

start_compose() {
    export BENCH_IMAGE="$image" BENCH_USER="$(id -u):$(id -g)" BENCH_PROJECT="$session"
    export BENCH_JAR="$jar" BENCH_NETWORK="$session" BENCH_TEMPLATE="$project/compose.nodes.yaml"
    export BENCH_COORDINATOR="$coordinator_ip" BENCH_INTERFACE="$device"
    export BENCH_OUTPUT="$out"
    args+=(--coordinator "$coordinator_ip")
    for index in "${!args[@]}"; do
        export "BENCH_ARG_$index=${args[index]}"
    done
    write_config > "$config"

    echo "Starting init and $nodes node containers with Docker Compose on $session"
    "${compose[@]}" up -d --pull never

    init_container=$("${compose[@]}" ps -aq init)
    docker logs --follow "$init_container" &
    logs_pid=$!
    wait "$logs_pid"
    logs_pid=
    local status
    status=$(docker wait "$init_container")
    return "$status"
}

capture_build() {
    checksum=
    image_id=$(docker image inspect --format '{{.Id}}' "$image")
    if command -v sha256sum >/dev/null; then
        checksum=$(sha256sum "$jar")
    elif command -v shasum >/dev/null; then
        checksum=$(shasum -a 256 "$jar")
    fi
}

record_environment() {
    local status=$1
    [[ "$command" != verify && -n "${init_container:-}" && -f "$out/environment.txt" ]] || return 0
    {
        printf 'started_at=%s\nfinished_at=%s\nduration_ms=%s\nexit_code=%s\n' \
            "$started_at" "$(date -u +%FT%TZ)" "$((SECONDS * 1000))" "$status"
        printf 'jar_path=build/libs/%s\nimage_id=%s\n' "${jar##*/}" "$image_id"
        if [[ -n "$checksum" ]]; then
            printf 'jar_sha256=%s\n' "${checksum%% *}"
        fi
    } >> "$out/environment.txt"
}

cleanup() {
    local status=$?
    if [[ -n "$logs_pid" ]]; then
        kill "$logs_pid" 2>/dev/null || true
        wait "$logs_pid" 2>/dev/null || true
    fi
    if [[ -n "$network" ]]; then
        "${compose[@]}" down --timeout 2 >/dev/null || true
        docker network rm "$network" >/dev/null || true
    fi
    rm -f -- "$config"
    record_environment "$status" || echo "Could not complete environment.txt" >&2
}

build_jar
prepare_output
prepare_image
if [[ "$command" != verify ]]; then capture_build; fi

session="udp-bench-$$-$RANDOM"
config=$(mktemp "${TMPDIR:-/tmp}/udp-bench-compose.XXXXXX")
compose=(docker compose --progress quiet --parallel 12 -p "$session" -f "$config")
network=
logs_pid=
init_container=
started_at=$(date -u +%FT%TZ)
SECONDS=0
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

create_network
start_compose
