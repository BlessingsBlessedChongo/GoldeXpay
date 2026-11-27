# Stage 1: build the jar.
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q package -DskipTests

# Stage 2: a small image with only Java and the jar, run as an unprivileged user.
FROM eclipse-temurin:17-jre
RUN useradd --system --no-create-home goldexpay
WORKDIR /app
COPY --from=build /app/target/goldexpay-*.jar app.jar
USER goldexpay
EXPOSE 8080
# Tuned to fit a 512 MB host: a modest heap, the low-overhead collector, smaller
# thread stacks, and the quick compiler so the service is up sooner after a sleep.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=50", "-XX:+UseSerialGC", "-Xss512k", "-XX:TieredStopAtLevel=1", "-XX:MaxMetaspaceSize=160m", "-jar", "app.jar"]
