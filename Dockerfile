FROM maven:3.9-eclipse-temurin-27 AS build

WORKDIR /build

# Resolve dependencies separately so source changes don't invalidate this layer.
COPY pom.xml .
RUN mvn -B dependency:go-offline

COPY config/ config/
COPY src/ src/
RUN mvn -B clean package

FROM eclipse-temurin:27-jre

WORKDIR /app

RUN groupadd --system app && useradd --system --gid app --home-dir /app app
COPY --from=build --chown=app:app /build/target/JConsole-1.0-SNAPSHOT-jar-with-dependencies.jar /app/JConsole.jar

USER app
ENTRYPOINT ["java", "-jar", "/app/JConsole.jar"]
