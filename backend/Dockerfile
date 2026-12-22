# Build context is backend/. Usage: --build-arg MODULE=gateway
# The build stage does not depend on MODULE, so Compose runs Maven once for all images.
# Seven parallel Maven downloads get rate-limited by Maven Central (HTTP 429).
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY . .
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q package -DskipTests

FROM eclipse-temurin:25-jre
ARG MODULE
RUN useradd --system --uid 10001 app
COPY --from=build /src/${MODULE}/target/${MODULE}-*.jar /app.jar
USER 10001
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=55", "-XX:+UseSerialGC", "-Duser.timezone=UTC", "-jar", "/app.jar"]
