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
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
