# syntax=docker/dockerfile:1@sha256:ecfaec9ed6d810b56388c508f4121597bfbba70d41a6dfeee4d8cad5f295fc32
#
# Single-process ReleaseFlow image used by docker-compose.demo.yml and CI.
# Orchestration, TLS termination, and secret management remain deployment
# responsibilities. The health check asks the management port, which reports the
# database too; that port is private and must never be published.

# ---- Maven seeds ------------------------------------------------------------
# maven-seed is a local Maven repository the runner already filled (--build-context
# maven-seed=...), so the build stage starts from it instead of fetching it from Maven Central a
# second time: the Release, CI, and Container workflows pass it (#188, #244). maven-dists is the
# runner's Maven itself, which only CI and Container pass: install-maven.sh takes a Maven that is
# already there without checking it again, so a release passes none and its build downloads Maven
# and checks it. A build given neither, such as a plain docker build, gets these empty ones.
FROM scratch AS maven-seed
FROM scratch AS maven-dists

# ---- Build stage ------------------------------------------------------------
FROM eclipse-temurin:21-jdk@sha256:928e6025be4491872ec701d072bf7a0699a91555b7a346b02b54f3729d832bea AS build
WORKDIR /app

# Fill the local repository before copying sources so source-only changes reuse this layer.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY scripts/install-maven.sh scripts/
# mvnw would download Maven itself, once, and without unzip, which this image lacks, it takes
# the .tar.gz, which distributionSha256Sum (the .zip's) does not match. install-maven.sh fetches
# the .zip with retries that wait out a 429, checks it, and installs it where mvnw looks, so
# mvnw only runs it (#188). A Maven from maven-dists is already there, so nothing is downloaded.
# The seeds stay in this stage: the runtime image copies only the JAR.
RUN --mount=type=bind,from=maven-seed,target=/tmp/maven-seed \
    --mount=type=bind,from=maven-dists,target=/tmp/maven-dists \
    mkdir -p /root/.m2/repository /root/.m2/wrapper/dists \
 && cp -a /tmp/maven-seed/. /root/.m2/repository/ \
 && cp -a /tmp/maven-dists/. /root/.m2/wrapper/dists/ \
 && chmod +x mvnw scripts/install-maven.sh \
 && scripts/install-maven.sh \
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
