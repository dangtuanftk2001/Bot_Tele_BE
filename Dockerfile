# Stage 1: Build ứng dụng Java với Maven
FROM maven:3.9.6-eclipse-temurin-17 AS builder
WORKDIR /app

# Dùng Google Maven Central mirror (Asia) để tránh lỗi 429 Too Many Requests trên IP build dùng chung của Render
RUN mkdir -p /root/.m2 && printf '<settings><mirrors><mirror><id>google-maven-central</id><name>GCS Maven Central mirror Asia</name><url>https://maven-central-asia.storage-download.googleapis.com/maven2/</url><mirrorOf>central</mirrorOf></mirror></mirrors></settings>\n' > /root/.m2/settings.xml

# Tách bước tải thư viện khỏi src để Docker cache được dependency khi chỉ sửa code Java
COPY pom.xml .
RUN mvn --batch-mode dependency:go-offline -DskipTests || true

COPY src ./src
RUN mvn --batch-mode clean package -DskipTests

# Stage 2: Chạy ứng dụng với JRE nhẹ
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
VOLUME /tmp
COPY --from=builder /app/target/be-bot-tele-0.0.1-SNAPSHOT.jar app.jar
ENTRYPOINT ["java", "-Duser.timezone=Asia/Ho_Chi_Minh", "-Xmx352m", "-Xms128m", "-XX:TieredStopAtLevel=1", "-jar", "/app/app.jar"]
