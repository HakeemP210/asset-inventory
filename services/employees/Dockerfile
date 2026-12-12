# ---------- Stage 1: build the JAR ----------
FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /app

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN ./mvnw -B dependency:go-offline

COPY src/ src/
RUN ./mvnw -B package -DskipTests

# ---------- Stage 2: run it ----------
FROM eclipse-temurin:21-jre-noble
WORKDIR /app
RUN useradd --system --no-create-home spring
COPY --from=build /app/target/*.jar app.jar
USER spring
ENTRYPOINT ["java", "-jar", "app.jar"]