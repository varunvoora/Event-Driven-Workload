FROM maven:3.9.11-eclipse-temurin-21-alpine AS builder
WORKDIR /workspace
COPY pom.xml .
COPY reliability-core/pom.xml reliability-core/pom.xml
COPY workload-producer/pom.xml workload-producer/pom.xml
COPY worker-service/pom.xml worker-service/pom.xml
COPY metric-source/pom.xml metric-source/pom.xml
COPY metric-reliability-adapter/pom.xml metric-reliability-adapter/pom.xml
COPY negative-test-campaign/pom.xml negative-test-campaign/pom.xml
COPY kpi-evaluation/pom.xml kpi-evaluation/pom.xml
COPY reliability-core/src reliability-core/src
COPY workload-producer/src workload-producer/src
RUN mvn -B -pl workload-producer -am -DskipTests package

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
COPY --from=builder /workspace/workload-producer/target/*.jar app.jar
RUN chown -R appuser:appgroup /app
USER appuser
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
