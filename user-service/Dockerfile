# Imagen del User Service (multi-stage): compila con Maven dentro de Docker, no hace falta JDK en el equipo.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 userservice
COPY --from=build /app/target/user-service-*.jar app.jar
USER userservice
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
