# Build stage
FROM maven:3.10-eclipse-temurin-27 AS build

WORKDIR /app

COPY . .

RUN mvn -B clean package -DskipTests

# Runtime stage
FROM eclipse-temurin:27-jre

WORKDIR /app

COPY --from=build /app/target/*.jar app.jar

EXPOSE 8080

CMD ["sh", "-c", "java -Dserver.port=${PORT:-8080} -Dserver.address=0.0.0.0 -jar app.jar"]
