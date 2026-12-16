# syntax=docker/dockerfile:1@sha256:ecfaec9ed6d810b56388c508f4121597bfbba70d41a6dfeee4d8cad5f295fc32
#
# Single-process ReleaseFlow image used by docker-compose.demo.yml and CI.
# Orchestration, TLS termination, and secret management remain deployment
# responsibilities. The health check asks the management port, which reports the
# database too; that port is private and must never be published.

# ---- Build stage ------------------------------------------------------------
FROM eclipse-temurin:21-jdk@sha256:928e6025be4491872ec701d072bf7a0699a91555b7a346b02b54f3729d832bea AS build
WORKDIR /app

# Fill the local repository before copying sources so source-only changes reuse this layer.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
# mvnw downloads maven-wrapper.jar, then Maven, from Maven Central and tries each once, so
# its first start is retried, five times with longer pauses, as
# scripts/ci/maven-wrapper-ready.sh does (#128). The jar never comes from the build context
# (.dockerignore), so whatever a failed attempt left is a bad download and goes. A retry runs
# with MVNW_VERBOSE for that command alone and keeps its output, so the log says why the
# download failed; it is never an ENV, and nothing here sets wrapper credentials to print.
RUN chmod +x mvnw \
 && attempt=1 \
 && for pause in 10 20 40 60 ""; do \
      if [ "$attempt" = 1 ]; then ./mvnw -B --no-transfer-progress --version >/dev/null && break; \
      else MVNW_VERBOSE=true ./mvnw -B --no-transfer-progress --version && break; fi; \
      rm -f .mvn/wrapper/maven-wrapper.jar; \
      [ -n "$pause" ] || exit 1; \
      echo "The Maven wrapper did not start (attempt $attempt of 5); trying again in $pause s." >&2; \
      sleep "$pause"; \
      attempt=$((attempt + 1)); \
    done \
 && ./mvnw -B --no-transfer-progress -Prelease -DskipTests \
      -Dskip.npm -Dspring-boot.repackage.skip=true \
      clean package \
 && rm -rf target
# The repository is filled by the build's own lifecycle, on the POM alone, never by
# dependency:go-offline: that resolves versions its own way and sometimes keeps a jar the
# build does not use in place of one it does (annotations 17.0.0 for 13.0, #188). Maven loads
# every plugin the build runs, skipped or not, so nothing the package step needs is missing.
# Node is installed here too, into node/, which .dockerignore keeps out of the context; npm
# needs package.json, so npm ci and the Tailwind build wait for the sources. Nothing compiles
# and nothing is repackaged, and target/ goes, so this layer holds only the repository and Node.

# frontend-maven-plugin runs the Tailwind build during `package`. The licence and
# notice are copied into the JAR's META-INF, so the build needs them here too.
COPY package.json package-lock.json postcss.config.cjs LICENSE NOTICE ./
COPY src/ src/
# The Release workflow passes the version from its tag; any other build keeps the POM's
# default. The JAR records it in its manifest. --offline: everything Maven needs is in the layer
# above, and an artifact it lacks fails the build here rather than reaching Maven Central.
# frontend-maven-plugin does not read Maven's offline flag: it finds Node installed above, and
# npm ci fetches from the npm registry. The commit is recorded with the version as the
# build's identity, a hash of which the public changelog's ETags carry; a build given
# none says unknown.
ARG RELEASEFLOW_VERSION=0.0.0-SNAPSHOT
ARG RELEASEFLOW_REVISION=unknown
RUN ./mvnw -B --no-transfer-progress --offline clean package -DskipTests -Prelease \
    -Drevision="${RELEASEFLOW_VERSION}" -Dreleaseflow.commit="${RELEASEFLOW_REVISION}"

# ---- Runtime stage ----------------------------------------------------------
FROM eclipse-temurin:21-jre-ubi10-minimal@sha256:3c0fe8f1dc2dc9b396b1c32bad0a4c34b3f28058d94c1e602922c45297875898 AS runtime
ARG RELEASEFLOW_VERSION=0.0.0-SNAPSHOT
# The commit the image was built from. Without it, the base image's own revision label
# would be inherited and name a commit of somebody else's repository.
ARG RELEASEFLOW_REVISION=unknown
# The source label is what links the GHCR package to its repository.
LABEL org.opencontainers.image.title="ReleaseFlow" \
      org.opencontainers.image.version="${RELEASEFLOW_VERSION}" \
      org.opencontainers.image.revision="${RELEASEFLOW_REVISION}" \
      org.opencontainers.image.source="https://github.com/hoangluongtran0309/ReleaseFlow" \
      org.opencontainers.image.licenses="Apache-2.0"
WORKDIR /app

COPY --from=build --chown=65534:65534 /app/target/releaseflow.jar app.jar
USER 65534:65534

# 8080 serves the product. 8081 is the management port: declared so an operator can
# see it, and deliberately never published by the Compose stack.
EXPOSE 8080 8081
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD ["curl", "--fail", "--silent", "--show-error", "--output", "/dev/null", "http://127.0.0.1:8081/actuator/health"]
ENTRYPOINT ["java", "-jar", "app.jar"]
