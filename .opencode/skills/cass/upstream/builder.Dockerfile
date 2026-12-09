FROM rust:bookworm@sha256:49b7b30d7c9511319995d1d5f6ad7a1859588064d6d8cb67dac487c548d71d86

# This image contains only the compiler and distribution toolchains. Project
# build scripts execute later as an unprivileged user, without host credentials.
RUN apt-get update && apt-get install -y --no-install-recommends \
    ca-certificates cmake clang gcc-mingw-w64-x86-64 \
    g++-mingw-w64-x86-64 git libclang-dev pkg-config python3 \
    && rm -rf /var/lib/apt/lists/*
RUN rustup toolchain install nightly-2026-08-31 --profile minimal \
    && rustup target add --toolchain nightly-2026-08-31 x86_64-pc-windows-gnu

ENV CARGO_BUILD_JOBS=2 \
    CARGO_TARGET_X86_64_PC_WINDOWS_GNU_LINKER=x86_64-w64-mingw32-gcc \
    CC_x86_64_pc_windows_gnu=x86_64-w64-mingw32-gcc \
    CXX_x86_64_pc_windows_gnu=x86_64-w64-mingw32-g++ \
    CARGO_HOME=/cache/cargo \
    HOME=/cache/home
WORKDIR /work
USER 65532:65532
