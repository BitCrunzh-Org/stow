# Stow server image (AC-24; ADR-0010; design §7, §8.8).
#
# Build from the repository root:
#   docker build -f infra/Dockerfile -t stow-server .
# Multi-arch (CI):
#   docker buildx build --platform linux/amd64,linux/arm64 -f infra/Dockerfile .
#
# No secrets in here: every password comes from the environment at run time.

# Build stage. The output is plain JVM bytecode and the files of the helper web
# app, so it always runs on the builder's own platform (no emulation) and is
# copied into each target image.
FROM --platform=$BUILDPLATFORM eclipse-temurin:21-jdk-noble AS build
WORKDIR /src
COPY . .
# installDist, not a fat jar: Flyway's and flyway-mysql's META-INF/services
# files stay in their own jars under lib/.
RUN ./gradlew --no-daemon --console=plain :server:installDist :apps:helper-web:wasmJsBrowserDistribution

# Run stage: Java 21 JRE, published for linux/amd64 and linux/arm64.
FROM eclipse-temurin:21-jre-noble

ENV STOW_LOG_DIR=/var/log/stow
# The helper web app, served under /helper. A blank value in .env turns it off.
ENV STOW_HELPER_WEB_DIR=/opt/stow/helper-web

# curl is for the Compose health check on /health. The server runs as the
# unprivileged user 10001 and may only write its log directory.
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system --gid 10001 stow \
    && useradd --system --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin stow \
    && mkdir -p /var/log/stow \
    && chown 10001:10001 /var/log/stow

WORKDIR /opt/stow
COPY --from=build /src/server/build/install/server /opt/stow
COPY --from=build /src/apps/helper-web/build/dist/wasmJs/productionExecutable /opt/stow/helper-web

EXPOSE 8080
USER 10001:10001
ENTRYPOINT ["/opt/stow/bin/server"]
