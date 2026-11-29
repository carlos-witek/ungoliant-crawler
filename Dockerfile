# One image recipe for all three services; build the jars first with ./gradlew bootJar.
FROM eclipse-temurin:21-jre
ARG SERVICE
COPY ${SERVICE}/build/libs/*.jar /app/app.jar
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
