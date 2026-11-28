FROM ubuntu:24.04

ENV DEBIAN_FRONTEND=noninteractive \
    LANG=C.UTF-8 \
    LC_ALL=C.UTF-8

# Install system dependencies for:
# - Kotlin CLI wrapper, GitHub Actions checkout/cache, pnpm/Node.js (curl, git, unzip, tar, zstd, libatomic1)
# - Compose Desktop / Skiko / AWT headless UI tests (fontconfig, freetype, fonts, X11/GL libs)
# - Playwright Chromium for Kotlin/Wasm (wasmJs) browser tests
RUN apt-get update && apt-get install -y --no-install-recommends \
      ca-certificates \
      curl \
      git \
      gzip \
      libatomic1 \
      locales \
      procps \
      tar \
      unzip \
      xz-utils \
      zstd \
      fonts-dejavu-core \
      libegl1 \
      libfontconfig1 \
      libfreetype6 \
      libgl1 \
      libx11-6 \
      libxext6 \
      libxfixes3 \
      libxi6 \
      libxrender1 \
      libxtst6 \
      libasound2t64 \
      libatk-bridge2.0-0t64 \
      libatk1.0-0t64 \
      libatspi2.0-0t64 \
      libcairo2 \
      libcups2t64 \
      libdbus-1-3 \
      libdrm2 \
      libexpat1 \
      libgbm1 \
      libnspr4 \
      libnss3 \
      libpango-1.0-0 \
      libxcomposite1 \
      libxdamage1 \
      libxkbcommon0 \
      libxrandr2 \
      libxshmfence1 \
    && rm -rf /var/lib/apt/lists/*

# Store all pre-baked caches outside $HOME because GitHub Actions overrides
# HOME=/github/home with a mounted runner directory in container jobs.
ENV CI_CACHE_ROOT=/opt/ci-cache \
    XDG_CACHE_HOME=/opt/ci-cache \
    XDG_DATA_HOME=/opt/ci-cache/data \
    KOTLIN_CLI_BOOTSTRAP_CACHE_DIR=/opt/ci-cache/JetBrains/Kotlin/cli \
    KOTLIN_SHARED_CACHE_DIR=/opt/ci-cache/JetBrains/Kotlin \
    GRADLE_USER_HOME=/opt/ci-cache/gradle \
    ANDROID_HOME=/opt/ci-cache/android-sdk \
    ANDROID_USER_HOME=/opt/ci-cache/android-home \
    PLAYWRIGHT_BROWSERS_PATH=/opt/ci-cache/ms-playwright \
    KOTLIN_CLI_NO_WELCOME_BANNER=1

RUN mkdir -p \
      "$KOTLIN_CLI_BOOTSTRAP_CACHE_DIR" \
      "$KOTLIN_SHARED_CACHE_DIR" \
      "$GRADLE_USER_HOME" \
      "$ANDROID_HOME/licenses" \
      "$ANDROID_USER_HOME" \
      "$PLAYWRIGHT_BROWSERS_PATH" \
      "$XDG_DATA_HOME" \
    && printf '\n8933bad161af4178b1185d1a37fbf41ea5269c55\nd56f5187479451eabf01fb78af6dfcb131a6481e\n24333f8a63b6825ea9c5514f83c2829b004d1fee\n' \
      > "$ANDROID_HOME/licenses/android-sdk-license" \
    && printf '\n84831b9409646a918e30573bab4c9c91346d8abd\n' \
      > "$ANDROID_HOME/licenses/android-sdk-preview-license"

WORKDIR /tmp/warmup
COPY . /tmp/warmup

# Warm up toolchains, Android SDK, Gradle, pnpm, Maven dependencies, plugin classpaths,
# JUnit console launcher, and Playwright Chromium/FFmpeg browsers.
# `./kotlin build` must succeed; `./kotlin check` is allowed to have test failures during
# warmup so a flaky test does not block image publication, followed by explicit cache checks.
RUN chmod +x ./kotlin ./.github/ci/cache-hash.sh \
    && ./kotlin build \
    && (./kotlin check || true) \
    && test -d "$KOTLIN_CLI_BOOTSTRAP_CACHE_DIR" \
    && test -d "$KOTLIN_SHARED_CACHE_DIR/.m2.cache" \
    && test -d "$KOTLIN_SHARED_CACHE_DIR/extract.cache" \
    && ls -A "$PLAYWRIGHT_BROWSERS_PATH" | grep -q . \
    && ./.github/ci/cache-hash.sh toolchain > "$CI_CACHE_ROOT/.toolchain-hash" \
    && ./.github/ci/cache-hash.sh deps > "$CI_CACHE_ROOT/.deps-hash" \
    && rm -rf \
         /tmp/warmup \
         "$KOTLIN_SHARED_CACHE_DIR/telemetry" \
         "$KOTLIN_SHARED_CACHE_DIR/fus" \
         /tmp/*

WORKDIR /workspace
