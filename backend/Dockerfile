# Build context is backend/. Usage: --build-arg MODULE=gateway
# The build stage does not depend on MODULE, so Compose runs Maven once for all images.
# Seven parallel Maven downloads get rate-limited by Maven Central (HTTP 429).
# Shared CI runners are rate-limited even for one run, so images download from Google's
# mirror of Maven Central. Override with --build-arg MAVEN_REPO=...
FROM eclipse-temurin:25-jdk AS build
ARG MAVEN_REPO=https://maven-central.storage-download.googleapis.com/maven2
WORKDIR /src
COPY . .
# MVNW_REPOURL moves the Maven download itself, the settings file moves the dependencies.
RUN printf '<settings><mirrors><mirror><id>central-mirror</id><mirrorOf>central</mirrorOf><url>%s</url></mirror></mirrors></settings>' "$MAVEN_REPO" > /tmp/settings.xml
RUN --mount=type=cache,target=/root/.m2 MVNW_REPOURL="$MAVEN_REPO" ./mvnw -B -q -s /tmp/settings.xml package -DskipTests

FROM eclipse-temurin:25-jre
ARG MODULE
RUN useradd --system --uid 10001 app
COPY --from=build /src/${MODULE}/target/${MODULE}-*.jar /app.jar
USER 10001
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=55", "-XX:+UseSerialGC", "-Duser.timezone=UTC", "-jar", "/app.jar"]
