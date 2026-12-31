# syntax=docker/dockerfile:1.7
FROM eclipse-temurin:25-jdk AS build

WORKDIR /app

COPY gradlew gradlew.bat ./
COPY gradle/ gradle/
COPY libs/ libs/
COPY build.gradle.kts settings.gradle ./

RUN chmod +x gradlew

RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew dependencies || true

COPY src/ src/

RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew jar copyDeps

FROM eclipse-temurin:25-jre

WORKDIR /app

# The last line is for the replay video of the front page: ffmpeg does not start without these.
RUN apt-get update && \
    DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        netcat-openbsd \
        libicu78 \
        fontconfig fonts-dejavu-core libfreetype6 \
        libva-drm2 libxcb1 libxcb-shm0 libasound2t64 libpulse0 \
    && rm -rf /var/lib/apt/lists/*

RUN mkdir -p logs .config data plugins

COPY --from=build /app/build/libs/server.jar ./server.jar
COPY --from=build /app/build/libs/lib ./lib

RUN groupadd --gid 10001 app && useradd --uid 10001 --gid app --home-dir /tmp --no-create-home --shell /usr/sbin/nologin app
COPY --chmod=755 docker-entrypoint.sh /docker-entrypoint.sh

ENV JAVA_OPTS="--enable-native-access=ALL-UNNAMED"
ENV JAVA_XMS=512m
ENV JAVA_XMX=2g

ENTRYPOINT ["/docker-entrypoint.sh"]
