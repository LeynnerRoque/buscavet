# Estágio 1: Build hermético a partir do contexto local versionado
FROM maven:3.9.6-eclipse-temurin-21 AS build
WORKDIR /project

# Copia descritores Maven primeiro para aproveitar cache de dependências
COPY pom.xml ./
COPY .mvn ./.mvn
COPY mvnw ./
RUN chmod +x ./mvnw

# Copia código-fonte e datasets nacionais necessários ao empacotamento
COPY src ./src
COPY data/national/buscavet_estabelecimentos.csv ./data/national/buscavet_estabelecimentos.csv
COPY data/calibration/reports/calibration_by_municipality.csv ./data/calibration/reports/calibration_by_municipality.csv

# Empacota o Quarkus fast-jar em modo batch (testes executados no CI)
RUN ./mvnw -B package -DskipTests

# Estágio 2: Runtime mínimo com usuário não-root (UID 185)
FROM eclipse-temurin:21-jre
ENV LANGUAGE='en_US:en'
WORKDIR /deployments

COPY --from=build --chown=185:185 /project/target/quarkus-app/lib/ /deployments/lib/
COPY --from=build --chown=185:185 /project/target/quarkus-app/*.jar /deployments/
COPY --from=build --chown=185:185 /project/target/quarkus-app/app/ /deployments/app/
COPY --from=build --chown=185:185 /project/target/quarkus-app/quarkus/ /deployments/quarkus/
COPY --from=build --chown=185:185 /project/data/national/buscavet_estabelecimentos.csv /deployments/data/national/buscavet_estabelecimentos.csv
COPY --from=build --chown=185:185 /project/data/calibration/reports/calibration_by_municipality.csv /deployments/data/calibration/reports/calibration_by_municipality.csv

EXPOSE 8080
USER 185

HEALTHCHECK --interval=30s --timeout=5s --start-period=45s --retries=3 \
  CMD curl -fsS http://127.0.0.1:8080/api/establishments/status || exit 1

ENTRYPOINT ["java", "-Dquarkus.http.host=0.0.0.0", "-Djava.util.logging.manager=org.jboss.logmanager.LogManager", "-jar", "/deployments/quarkus-run.jar"]
