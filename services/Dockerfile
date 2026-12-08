# Multi-stage Dockerfile for all 4 FinFlow Spring Boot services (ARM64 + AMD64 compatible)
# Build example:
#   docker build --build-arg SERVICE_MODULE=payment-service -f services/Dockerfile services

FROM eclipse-temurin:21-jdk-jammy AS builder
WORKDIR /workspace

# Copy Maven wrapper & POMs first for layer caching
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY mock-core-esb/pom.xml mock-core-esb/pom.xml
COPY payment-service/pom.xml payment-service/pom.xml
COPY notification-service/pom.xml notification-service/pom.xml
COPY audit-service/pom.xml audit-service/pom.xml

RUN chmod +x mvnw && ./mvnw -B dependency:go-offline || true

# Copy all module sources and package the requested service
COPY mock-core-esb/src mock-core-esb/src
COPY payment-service/src payment-service/src
COPY notification-service/src notification-service/src
COPY audit-service/src audit-service/src

ARG SERVICE_MODULE
RUN test -n "$SERVICE_MODULE" || (echo "SERVICE_MODULE build-arg is required" && exit 1)
RUN ./mvnw -B -pl "${SERVICE_MODULE}" -am -DskipTests package \
    && cp "${SERVICE_MODULE}/target/${SERVICE_MODULE}-"*.jar /workspace/app.jar \
    && rm -f /workspace/app.jar.original

FROM eclipse-temurin:21-jre-jammy AS runtime
WORKDIR /app

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system finflow \
    && useradd --system --gid finflow finflow

COPY --from=builder /workspace/app.jar /app/app.jar
RUN chown finflow:finflow /app/app.jar

USER finflow

ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom"

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
