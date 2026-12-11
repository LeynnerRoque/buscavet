# Estágio 1: Build local reprodutível (sem git clone remoto)
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /project

COPY pom.xml ./
RUN mvn -B dependency:go-offline

COPY src ./src
COPY data/national/buscavet_estabelecimentos.csv ./data/national/buscavet_estabelecimentos.csv
COPY data/calibration/reports/calibration_by_municipality.csv ./data/calibration/reports/calibration_by_municipality.csv

# Executa build com verificação automatizada de testes
RUN mvn -B clean verify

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

ENTRYPOINT ["java", "-Dquarkus.http.host=0.0.0.0", "-Djava.util.logging.manager=org.jboss.logmanager.LogManager", "-jar", "/deployments/quarkus-run.jar"]
