# Stage 1: Build Quarkus fast-jar and custom minimal jlink JRE (C-001, NFR-007, ADR-003)
FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /app

COPY pom.xml .
COPY .mvn .mvn
COPY mvnw .
RUN chmod +x mvnw && ./mvnw dependency:go-offline -B

COPY src src
RUN ./mvnw package -DskipTests -B

RUN jlink \
    --add-modules java.base,java.logging,java.management,java.naming,java.net.http,java.security.jgss,java.security.sasl,java.sql,java.xml,jdk.crypto.ec,jdk.unsupported \
    --strip-debug \
    --no-man-pages \
    --no-header-files \
    --compress=zip-6 \
    --output /custom-jre

# Stage 2: Minimal runtime image
FROM alpine:3.21
RUN addgroup -S som && adduser -S som -G som
ENV JAVA_HOME=/opt/jre
ENV PATH="${JAVA_HOME}/bin:${PATH}"

COPY --from=build /custom-jre /opt/jre
WORKDIR /app
COPY --from=build --chown=som:som /app/target/quarkus-app/lib/ /app/lib/
COPY --from=build --chown=som:som /app/target/quarkus-app/*.jar /app/
COPY --from=build --chown=som:som /app/target/quarkus-app/app/ /app/app/
COPY --from=build --chown=som:som /app/target/quarkus-app/quarkus/ /app/quarkus/

USER som
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-Djava.util.logging.manager=org.jboss.logmanager.LogManager", "-jar", "/app/quarkus-run.jar"]
