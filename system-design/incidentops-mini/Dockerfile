# Stage 1 has Maven and the JDK. None of it ends up in the image we run.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
# Copying the pom alone first lets Docker reuse the downloaded libraries when only our code changed.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/target/app.jar app.jar
# If someone breaks into the app, they should not also be root in the container.
USER 1000
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
