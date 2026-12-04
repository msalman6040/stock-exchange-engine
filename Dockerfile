# Build stage
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q package -DskipTests

# Runtime stage: small JRE image, non-root user
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN addgroup -S exchange && adduser -S exchange -G exchange && mkdir /data && chown exchange:exchange /data
COPY --from=build /app/target/stock-exchange-engine-1.0.0.jar app.jar
USER exchange
ENV EXCHANGE_JOURNAL_PATH=/data/journal.log
VOLUME /data
EXPOSE 8080
ENTRYPOINT ["java", "-XX:+UseZGC", "-jar", "app.jar"]
