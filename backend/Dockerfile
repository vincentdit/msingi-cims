# ---- build
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY src ./src
# b379: Maven's downloads stay in a build cache between builds (not in the image), so a new base image no longer means fetching
# every library again; dependency:go-offline is gone (it hung for 45 minutes on 15 December 2026). A stalled download fails after
# two minutes and is retried, instead of hanging the deployment.
# b422: CI passes Google's mirror of Maven Central (Central turns GitHub's shared machines away with HTTP 429); builds on the server
# leave it empty and download from Central as before
ARG MAVEN_MIRROR=
RUN if [ -n "$MAVEN_MIRROR" ]; then printf '<settings><mirrors><mirror><id>mirror</id><url>%s</url><mirrorOf>central</mirrorOf></mirror></mirrors></settings>\n' "$MAVEN_MIRROR" > /usr/share/maven/conf/settings.xml; fi
RUN --mount=type=cache,id=cims-m2,target=/root/.m2 \
    for i in 1 2; do mvn -B -ntp -Daether.connector.connectTimeout=30000 -Daether.connector.requestTimeout=120000 \
        -Daether.connector.http.retryHandler.count=5 package -DskipTests && exit 0; echo "build failed - trying again in 60 s"; sleep 60; done; exit 1

# ---- run (non-root)
FROM eclipse-temurin:21-jre
# the base image's Ubuntu packages to their latest security fixes (e.g. apt CVE-2026-109518) at every build
# b345: Tesseract reads scanned certificates and transcripts (English) for the Admissions Office's suggestions
RUN apt-get update && apt-get upgrade -y --no-install-recommends \
    && apt-get install -y --no-install-recommends tesseract-ocr tesseract-ocr-eng \
    && rm -rf /var/lib/apt/lists/*
# b428: the Ubuntu base carries Canonical's pebble service manager (a Go program, with Go's CVE-2026-97044); CIMS starts java
# directly and never uses it, so it goes
RUN rm -f /usr/bin/pebble
RUN useradd --system --uid 10001 cims
WORKDIR /app
COPY --from=build /src/target/cims-backend-*.jar app.jar
USER cims
EXPOSE 8085
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
