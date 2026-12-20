# Development stand-in (never deployed to production)
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
# b422: CI passes Google's mirror of Maven Central (Central turns GitHub's shared machines away with HTTP 429); builds on the server
# leave it empty and download from Central as before
ARG MAVEN_MIRROR=
RUN if [ -n "$MAVEN_MIRROR" ]; then printf '<settings><mirrors><mirror><id>mirror</id><url>%s</url><mirrorOf>central</mirrorOf></mirror></mirrors></settings>\n' "$MAVEN_MIRROR" > /usr/share/maven/conf/settings.xml; fi
RUN for i in 1 2; do mvn -q -B dependency:go-offline && exit 0; echo "download failed - trying again in 60 s"; sleep 60; done; exit 1
COPY src ./src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 mock && mkdir /data && chown mock /data
WORKDIR /app
COPY --from=build /src/target/*.jar app.jar
USER mock
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
