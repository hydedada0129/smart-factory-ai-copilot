# Responsibility: builds the backend jar, then runs it without build tools and without root.
# Tests are not run here: they need the databases (see README.md).
FROM maven:3.9-eclipse-temurin-21-alpine AS build
WORKDIR /src
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -DskipTests package && mv target/backend-*.jar /app.jar

FROM eclipse-temurin:21-jre-alpine
# Security fixes released after the base image was built.
RUN apk upgrade --no-cache
COPY --from=build /app.jar /app/app.jar
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --interval=5s --timeout=8s --start-period=90s --retries=5 CMD wget -q -O /dev/null http://127.0.0.1:8080/api/health
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-jar", "/app/app.jar"]
