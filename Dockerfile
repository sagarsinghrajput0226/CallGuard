# syntax=docker/dockerfile:1

# --- Build Stage ---
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build

# Cache Maven artifacts across BuildKit builds without relying on any host ~/.m2 cache
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B dependency:go-offline

# Build repackaged Spring Boot executable JAR
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B package -DskipTests

# Compile lightweight zero-dependency Java healthcheck utility
RUN mkdir -p /healthcheck && printf '%s\n' \
    'import java.net.HttpURLConnection;' \
    'import java.net.URL;' \
    'public class HealthCheck {' \
    '  public static void main(String[] args) throws Exception {' \
    '    HttpURLConnection conn = (HttpURLConnection) new URL(args[0]).openConnection();' \
    '    conn.setConnectTimeout(3000);' \
    '    conn.setReadTimeout(3000);' \
    '    conn.setRequestMethod("GET");' \
    '    System.exit(conn.getResponseCode() == 200 ? 0 : 1);' \
    '  }' \
    '}' > /healthcheck/HealthCheck.java \
    && javac /healthcheck/HealthCheck.java

# --- Runtime Stage ---
FROM eclipse-temurin:21.0.9_10-jre-alpine
WORKDIR /app

RUN addgroup -S callguard \
    && adduser -S -G callguard callguard \
    && mkdir -p /var/lib/callguard/data \
    && chown -R callguard:callguard /app /var/lib/callguard

COPY --from=builder --chown=callguard:callguard /build/target/callguard-1.0.0.jar /app/app.jar
COPY --from=builder --chown=callguard:callguard /healthcheck/HealthCheck.class /app/HealthCheck.class

VOLUME ["/var/lib/callguard/data"]
EXPOSE 8080

ENV SPRING_PROFILES_ACTIVE=docker

USER callguard:callguard

HEALTHCHECK --interval=15s --timeout=5s --start-period=25s --retries=3 \
    CMD ["java", "-cp", "/app", "HealthCheck", "http://127.0.0.1:8080/v3/api-docs"]

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-XX:+UseG1GC", "-XX:+ExitOnOutOfMemoryError", "-Djava.security.egd=file:/dev/./urandom", "-jar", "/app/app.jar"]
