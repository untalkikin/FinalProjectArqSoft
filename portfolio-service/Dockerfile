# Imagen del Portfolio Service (multi-stage). Solo la usa el perfil 'app' de docker-compose.yml.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 portfolio
COPY --from=build /app/target/portfolio-service-*.jar app.jar
USER portfolio
EXPOSE 8083
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
