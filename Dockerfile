# Build stage
FROM maven:3.10-eclipse-temurin-27 AS build

WORKDIR /app

COPY . .

RUN mvn -B clean package -DskipTests

# Runtime stage
FROM eclipse-temurin:27-jre

WORKDIR /app

COPY --from=build /app/target/*.jar app.jar

# JVM start-up flags for a 1 vCPU container: C1-only JIT and the serial GC cut CPU contention while Spring boots.
# Override at runtime with a JAVA_OPTS project env var in Vercel (JAVA_OPTS="" restores the JVM defaults).
ENV JAVA_OPTS="-XX:TieredStopAtLevel=1 -XX:+UseSerialGC"

EXPOSE 8080

CMD ["sh", "-c", "java $JAVA_OPTS -Dserver.port=${PORT:-8080} -Dserver.address=0.0.0.0 -jar app.jar"]
