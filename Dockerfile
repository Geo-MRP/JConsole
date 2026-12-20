FROM eclipse-temurin:27-jdk AS build

WORKDIR /build

# Install Maven
RUN apt-get update && \
    apt-get install -y --no-install-recommends maven && \
    rm -rf /var/lib/apt/lists/*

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
