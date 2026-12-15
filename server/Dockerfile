# syntax=docker/dockerfile:1.7
# Multi-stage build so `git clone && docker compose up -d` works out of the box without local JDK/Maven.
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B package -DskipTests

# Uses glibc-based Temurin JRE 25 so ONNX Runtime JNI binaries load cleanly on CPU hosts.
FROM eclipse-temurin:25-jre AS runtime
WORKDIR /app

COPY --from=build /build/target/omi-ai-*.jar /app/app.jar

EXPOSE 8080
ENTRYPOINT ["java", "-XX:+UseCompactObjectHeaders", "--enable-native-access=ALL-UNNAMED", "-jar", "/app/app.jar"]
