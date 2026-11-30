FROM eclipse-temurin:21-jdk AS build
WORKDIR /src

# Build files go first so that dependency layers survive source changes
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle ./gradle
# A Windows checkout may leave CRLF endings, which break the shell script
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew && ./gradlew --no-daemon dependencies > /dev/null

COPY src ./src
RUN ./gradlew --no-daemon buildFatJar

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S app && adduser -S app -G app
COPY --from=build /src/build/libs/thetome-server.jar ./
USER app

ENV PORT=8080
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s --start-period=20s \
    CMD wget -q -O /dev/null "http://127.0.0.1:${PORT}/health" || exit 1

# The target VPS has 1 GB of RAM
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-XX:+ExitOnOutOfMemoryError", "-jar", "thetome-server.jar"]
