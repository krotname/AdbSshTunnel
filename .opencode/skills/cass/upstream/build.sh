#!/bin/sh
set -eu
export CARGO_BUILD_JOBS=2
export CARGO_TARGET_DIR=/cache/target
export CARGO_TARGET_X86_64_PC_WINDOWS_GNU_RUSTFLAGS='-C target-feature=+crt-static'
export CARGO_TARGET_X86_64_PC_WINDOWS_GNU_LINKER=/work/recipe/linker.py
revision=74a4caf6c906fc4b637e536a0bf3c1ebb5a527c9
case "${1:-}" in
  fetch)
    git init /work/cass
    cd /work/cass
    git remote add origin https://github.com/Dicklesworthstone/coding_agent_session_search.git
    git fetch --depth 1 origin "$revision"
    git checkout --detach FETCH_HEAD
    test "$(git rev-parse HEAD)" = "$revision"
    cargo +nightly-2026-08-31 fetch --locked --target x86_64-pc-windows-gnu --target x86_64-unknown-linux-gnu
    ;;
  build)
    cd /work/cass
    test "$(git rev-parse HEAD)" = "$revision"
    test -z "$(git status --porcelain --untracked-files=all)"
    mkdir -p /cache/link-libs /work/artifact
    ln -sf /usr/x86_64-w64-mingw32/lib/libkernel32.a /cache/link-libs/libKernel32.a
    cp /work/recipe/linker.py /cache/link-libs/linker.py
    chmod +x /cache/link-libs/linker.py
    export CARGO_TARGET_X86_64_PC_WINDOWS_GNU_LINKER=/cache/link-libs/linker.py
    printf 'int main(void) { return 0; }\n' > /cache/link-libs/probe.c
    /cache/link-libs/linker.py /cache/link-libs/probe.c -lKernel32 /STACK:8388608 -o /cache/link-libs/probe.exe
    x86_64-w64-mingw32-objdump -p /cache/link-libs/probe.exe | grep -q 'SizeOfStackReserve.*00800000'
    cargo +nightly-2026-08-31 build --offline --locked --release --bin cass --target x86_64-pc-windows-gnu
    test -z "$(git status --porcelain --untracked-files=all)"
    git rev-parse HEAD > /work/artifact/upstream-commit.txt
    git status --porcelain --untracked-files=all > /work/artifact/source-status.txt
    cp /cache/target/x86_64-pc-windows-gnu/release/cass.exe /work/artifact/cass.exe
    cp Cargo.lock /work/artifact/Cargo.lock
    x86_64-w64-mingw32-objdump -p /work/artifact/cass.exe > /work/artifact/pe-imports.txt
    sha256sum /work/artifact/cass.exe > /work/artifact/cass.exe.sha256
    ;;
  *) echo 'Expected fetch or build' >&2; exit 2 ;;
esac
