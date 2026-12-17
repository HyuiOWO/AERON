# Dev container for AERON Browser.
# Provides JDK 17, Android SDK + NDK and Rust toolchain so the whole project
# (Kotlin/Compose + Rust core + UniFFI) can be built. Opening this in GitHub
# Codespaces uses a 2-CPU machine by default to stay within the free tier.
FROM mcr.microsoft.com/devcontainers/base:ubuntu-22.04

ENV DEBIAN_FRONTEND=noninteractive \
    ANDROID_HOME=/opt/android-sdk \
    ANDROID_NDK_HOME=/opt/android-ndk \
    JAVA_HOME=/usr/lib/jvm/temurin-17-jdk

RUN apt-get update && apt-get install -y --no-install-recommends \
        unzip curl git ca-certificates build-essential \
        openjdk-17-jdk-headless \
    && rm -rf /var/lib/apt/lists/*

# Android command-line tools
RUN mkdir -p ${ANDROID_HOME}/cmdline-tools && cd ${ANDROID_HOME}/cmdline-tools \
    && curl -sSL https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip -o cmd.zip \
    && unzip -q cmd.zip && mv cmdline-tools latest && rm cmd.zip \
    && yes | ${ANDROID_HOME}/cmdline-tools/latest/bin/sdkmanager --licenses || true

# Rust toolchain (rustup) — the devcontainer "rust" feature can also provide this.
RUN curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y
ENV PATH="/root/.cargo/bin:${PATH}"

# NDK symlink so ANDROID_NDK_HOME points at the installed NDK.
RUN ${ANDROID_HOME}/cmdline-tools/latest/bin/sdkmanager "ndk;26.1.10909125" \
    && ln -s ${ANDROID_HOME}/ndk/26.1.10909125 ${ANDROID_NDK_HOME}

CMD ["bash"]
