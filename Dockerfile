FROM node:22-bookworm-slim AS panel
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci --ignore-scripts --no-audit --no-fund
COPY web/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /project
COPY pom.xml ./
COPY src/main/ src/main/
COPY --from=panel /web/dist/ web/dist/
RUN --mount=type=cache,target=/root/.m2 mvn --batch-mode --no-transfer-progress -DskipTests package

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build /project/target/lastpair.jar ./
USER 10001:10001
EXPOSE 8091
ENTRYPOINT ["java", "-jar", "lastpair.jar"]
