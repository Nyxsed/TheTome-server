# Where the JAR comes from: "build" compiles it from the sources, "prebuilt" takes a ready
# thetome-server.jar from the build context (deploy.ps1 does that, so the VPS never runs Gradle)
ARG JAR_FROM=build

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src

# Build files go first so that dependency layers survive source changes
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle ./gradle
# A Windows checkout may leave CRLF endings, which break the shell script
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew && ./gradlew --no-daemon dependencies > /dev/null

COPY src ./src
RUN ./gradlew --no-daemon buildFatJar && mkdir /out && cp build/libs/thetome-server.jar /out/

FROM scratch AS prebuilt
COPY thetome-server.jar /out/

# BuildKit skips the stage that is not selected
FROM ${JAR_FROM} AS jar

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S app && adduser -S app -G app
COPY --from=jar /out/thetome-server.jar ./
USER app

ENV PORT=8080
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s --start-period=20s \
    CMD wget -q -O /dev/null "http://127.0.0.1:${PORT}/health" || exit 1

# The target VPS has 1 GB of RAM
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-XX:+ExitOnOutOfMemoryError", "-jar", "thetome-server.jar"]
