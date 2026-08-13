# Stage 1: Build ứng dụng Java với Maven
FROM maven:3.9.6-eclipse-temurin-17 AS builder
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN mvn --batch-mode clean package -DskipTests

# Stage 2: Chạy ứng dụng với JRE nhẹ
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
VOLUME /tmp
COPY --from=builder /app/target/be-bot-tele-0.0.1-SNAPSHOT.jar app.jar
ENTRYPOINT ["java", "-Xmx256m", "-Xms128m", "-Xss512k", "-XX:TieredStopAtLevel=1", "-noverify", "-Dspring.main.lazy-initialization=true", "-jar", "/app/app.jar"]
