# MyChart Ethiopia: one image with the API and the web app (served from the same origin).
# Build:  docker build -t mychart .

FROM node:22-alpine AS web
WORKDIR /web
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

FROM eclipse-temurin:21-jdk AS api
WORKDIR /src
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -q -B dependency:go-offline
COPY src src
COPY --from=web /web/dist src/main/resources/static
RUN ./mvnw -q -B -DskipTests package && cp target/MyChart-*.jar /src/app.jar

FROM eclipse-temurin:21-jre
RUN groupadd --system --gid 10001 mychart && useradd --system --uid 10001 --gid mychart --no-create-home mychart
WORKDIR /app
COPY --from=api /src/app.jar /app/app.jar
USER 10001:10001
EXPOSE 8080
ENV SPRING_PROFILES_ACTIVE=prod \
    TZ=UTC \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
