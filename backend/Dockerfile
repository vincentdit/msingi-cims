# ---- build
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package -DskipTests

# ---- run (non-root)
FROM eclipse-temurin:21-jre
# the base image's Ubuntu packages to their latest security fixes (e.g. apt CVE-2026-109518) at every build
# b345: Tesseract reads scanned certificates and transcripts (English) for the Admissions Office's suggestions
RUN apt-get update && apt-get upgrade -y --no-install-recommends \
    && apt-get install -y --no-install-recommends tesseract-ocr tesseract-ocr-eng \
    && rm -rf /var/lib/apt/lists/*
RUN useradd --system --uid 10001 cims
WORKDIR /app
COPY --from=build /src/target/cims-backend-*.jar app.jar
USER cims
EXPOSE 8085
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
