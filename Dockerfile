# Build context: parent banking directory.
FROM maven:3.9.12-eclipse-temurin-25@sha256:4f82a03a7d6679281952d628131299b1be88d7030a49c6a2b7d2ba2642e44e3e AS maven
FROM eclipse-temurin:25.0.5.1_2-jdk@sha256:a3004be8af9de358fb952d3535a3c3475d16d32430b9dff29f91a6fb8f9c8677 AS build
COPY --from=maven /usr/share/maven /usr/share/maven
ENV PATH="/usr/share/maven/bin:${PATH}"
WORKDIR /workspace
COPY obs-tls/pom.xml obs-tls/pom.xml
COPY obs-tls/src obs-tls/src
RUN mvn -B -ntp -f obs-tls/pom.xml install -DskipTests
COPY obs-statement-service/pom.xml .
COPY obs-statement-service/src src
RUN mvn -B -ntp -DskipTests package
FROM eclipse-temurin:25.0.5.1_2-jre@sha256:daac5882d913911e9e6a8636545b89fa774963a97a2f18f57825d288246ff15a
WORKDIR /app
COPY --from=build --chown=10001:10001 /workspace/target/obs-statement-service-0.1.0-SNAPSHOT.jar /app/statement.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", \
            "-Dio.netty.handler.ssl.noOpenSsl=true", \
            "-Dio.grpc.netty.shaded.io.netty.handler.ssl.noOpenSsl=true", \
            "-Djdk.tls.client.protocols=TLSv1.3", \
            "-Djdk.tls.server.protocols=TLSv1.3", \
            "-Djdk.tls.namedGroups=X25519MLKEM768", \
            "-jar", "/app/statement.jar"]
