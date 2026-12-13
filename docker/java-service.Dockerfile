# Multi-stage build for a Spring Boot service in this Maven reactor.
# Build from the repository root:  docker build -f docker/java-service.Dockerfile --build-arg MODULE=api-service .
ARG MODULE=api-service

FROM maven:3.9-eclipse-temurin-21 AS build
ARG MODULE
WORKDIR /src
# Resolve dependencies first for better layer caching
COPY pom.xml .
COPY medtraj-core/pom.xml medtraj-core/
COPY medtraj-common/pom.xml medtraj-common/
COPY api-service/pom.xml api-service/
COPY extraction-service/pom.xml extraction-service/
RUN --mount=type=cache,target=/root/.m2 mvn -q -B -pl ${MODULE} -am dependency:go-offline -DskipTests || true
COPY . .
RUN --mount=type=cache,target=/root/.m2 mvn -B -pl ${MODULE} -am package -DskipTests \
    && cp ${MODULE}/target/${MODULE}-*.jar /app.jar

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 medtraj && mkdir -p /app/drivers
USER medtraj
WORKDIR /app
COPY --from=build /app.jar app.jar
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75"
EXPOSE 8080 8081
# Started through Spring Boot's PropertiesLauncher so that JDBC drivers MedTrajectory does not bundle (e.g. Oracle's,
# whose licence is not GPL-compatible) can be added as jars in /app/drivers, by an image built FROM this one.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -Dloader.path=/app/drivers -cp /app/app.jar org.springframework.boot.loader.launch.PropertiesLauncher"]
