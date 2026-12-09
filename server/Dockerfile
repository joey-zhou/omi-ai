FROM eclipse-temurin:25-jre-alpine AS runtime
WORKDIR /app

# Populated once server artifact is built (mvn -f server/pom.xml package)
COPY target/*.jar /app/app.jar

EXPOSE 8080
ENTRYPOINT ["java", "-XX:+UseCompactObjectHeaders", "-jar", "/app/app.jar"]
