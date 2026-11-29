# ============================================================
#  Dockerfile — Supermercado API
#  Build multi-etapa con imagen oficial de Maven (evita errores de wrapper/CRLF)
# ============================================================

# ── Etapa 1: build ─────────────────────────────────────────
FROM maven:3.9-eclipse-temurin-21-alpine AS build
WORKDIR /app

# Descargar dependencias aprovechando caché de capas
COPY pom.xml ./
RUN mvn dependency:go-offline -B

# Compilar código fuente
COPY src src
RUN mvn package -DskipTests -B

# ── Etapa 2: runtime ───────────────────────────────────────
FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
USER appuser
COPY --from=build /app/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
