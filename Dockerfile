# syntax=docker/dockerfile:1

# ---- Build: compile and package the Spring Boot jar ----
FROM eclipse-temurin:21.0.13.1_2-jdk-alpine AS build
WORKDIR /workspace

# Resolve dependencies first so they are cached until the POM changes.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 sh mvnw -B -q dependency:go-offline

COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 sh mvnw -B -q package -DskipTests -Djacoco.skip=true

# Split the jar into layers (dependencies change rarely, application code often).
RUN java -Djarmode=tools -jar target/job-posting-watcher-*.jar extract --layers --launcher \
      --destination target/extracted

# ---- Run: small JRE image, non-root ----
FROM eclipse-temurin:21.0.13.1_2-jre-alpine
WORKDIR /app

RUN addgroup -S watcher && adduser -S -G watcher -H -s /sbin/nologin watcher

COPY --from=build /workspace/target/extracted/dependencies/ ./
COPY --from=build /workspace/target/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/target/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/target/extracted/application/ ./

USER watcher

# The watchlist is mounted here in standalone mode (see docker-compose.yml).
ENV WATCHER_WATCHLIST_PATH=/config/watchlist.yml \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
