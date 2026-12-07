#!/usr/bin/env bash
# Сборка ядра Kingdom Engine под Linux.
#
# Использование:
#   engine/scripts/build.sh                # обычная сборка
#   engine/scripts/build.sh --release      # сборка с оптимизацией
#   engine/scripts/build.sh --release --test
#   engine/scripts/build.sh --release --all # Windows и Linux
#
# Нужен Rust toolchain и protoc:
#   rustup target add x86_64-unknown-linux-gnu
#   apt-get install -y protobuf-compiler   # или PROTOC=<путь>
set -euo pipefail

ENGINE_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ENGINE_ROOT"

RELEASE=""
TEST=""
TARGETS=()

while [[ $# -gt 0 ]]; do
    case "$1" in
        --release) RELEASE="--release"; shift ;;
        --test) TEST="--test"; shift ;;
        --all) TARGETS=("x86_64-unknown-linux-gnu" "x86_64-pc-windows-msvc"); shift ;;
        --target) TARGETS+=("$2"); shift 2 ;;
        *) echo "неизвестный аргумент: $1" >&2; exit 2 ;;
    esac
done

if ! command -v cargo >/dev/null 2>&1; then
    echo "cargo не найден: установите Rust или добавьте его в PATH" >&2
    exit 1
fi
if [[ -z "${PROTOC:-}" ]] && ! command -v protoc >/dev/null 2>&1; then
    echo "protoc не найден: установите protobuf-compiler или задайте PROTOC" >&2
    exit 1
fi

copy_dist() {
    local target="$1" profile="$2"
    local built="$ENGINE_ROOT/target/$target/$profile"
    [[ -d "$built" ]] || return 0
    local dist="$ENGINE_ROOT/dist/$target/$profile"
    mkdir -p "$dist"
    find "$built" -maxdepth 1 -type f -name 'kingdom-engine-*' \
        ! -name '*.d' ! -name '*.pdb' -exec cp -f {} "$dist/" \;
    echo "[kingdom-engine] готово: $dist"
}

if [[ ${#TARGETS[@]} -eq 0 ]]; then
    if [[ -n "$RELEASE" ]]; then cargo build --release; else cargo build; fi
    if [[ -n "$TEST" ]]; then cargo test; fi
else
    for target in "${TARGETS[@]}"; do
        if [[ -n "$RELEASE" ]]; then cargo build --release --target "$target"; else cargo build --target "$target"; fi
        if [[ -n "$RELEASE" ]]; then copy_dist "$target" release; else copy_dist "$target" debug; fi
    done
    if [[ -n "$TEST" ]]; then cargo test; fi
fi

echo "[kingdom-engine] готово"
