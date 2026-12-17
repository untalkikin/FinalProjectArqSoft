# Imagen del Analytics & Notification Service (multi-stage): compila con Maven dentro de Docker.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 analytics
COPY --from=build /app/target/analytics-notification-service-*.jar app.jar
USER analytics
EXPOSE 8086
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
