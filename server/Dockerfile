# Build executable JAR first: mvn -f server/pom.xml package -DskipTests
# Uses glibc-based Temurin JRE 25 so ONNX Runtime JNI binaries load cleanly on CPU hosts.
FROM eclipse-temurin:25-jre AS runtime
WORKDIR /app

COPY target/omi-ai-*.jar /app/app.jar

EXPOSE 8080
ENTRYPOINT ["java", "-XX:+UseCompactObjectHeaders", "--enable-native-access=ALL-UNNAMED", "-jar", "/app/app.jar"]
