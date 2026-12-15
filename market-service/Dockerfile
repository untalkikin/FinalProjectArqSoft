# Imagen del Market Service (multi-stage). Solo la usa el perfil 'app' de docker-compose.yml.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 market
COPY --from=build /app/target/market-service-*.jar app.jar
USER market
EXPOSE 8082
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
