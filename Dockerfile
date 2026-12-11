# Estágio 1: Build local reprodutível com imagem oficial pinada por digest SHA-256 (multi-arch: linux/amd64, linux/arm64)
# Origem verificada via Docker Hub Registry v2 (registry-1.docker.io/v2/library/maven/manifests/3.9.9-eclipse-temurin-21) em 2026-12-11
FROM maven:3.9.9-eclipse-temurin-21@sha256:3a4ab3276a087bf276f79cae96b1af04f53731bec53fb2e651aca79e4b10211e AS build
WORKDIR /project

COPY pom.xml ./
RUN mvn -B dependency:go-offline

COPY src ./src
COPY data/national/buscavet_estabelecimentos.csv ./data/national/buscavet_estabelecimentos.csv
COPY data/calibration/reports/calibration_by_municipality.csv ./data/calibration/reports/calibration_by_municipality.csv

# Executa build com verificação automatizada de testes
RUN mvn -B clean verify

# Estágio 2: Runtime mínimo com usuário não-root (UID 185) e imagem oficial pinada por digest SHA-256 (multi-arch)
# Origem verificada via Docker Hub Registry v2 (registry-1.docker.io/v2/library/eclipse-temurin/manifests/21-jre) em 2026-12-11
FROM eclipse-temurin:21-jre@sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b
ENV LANGUAGE='en_US:en'
WORKDIR /deployments

# Aplica correções de segurança de pacotes do sistema operacional (ex.: CVE-2026-136270 em glibc/libc6) sem pacotes extras
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y --no-install-recommends \
    && rm -rf /var/lib/apt/lists/*

COPY --from=build --chown=185:185 /project/target/quarkus-app/lib/ /deployments/lib/
COPY --from=build --chown=185:185 /project/target/quarkus-app/*.jar /deployments/
COPY --from=build --chown=185:185 /project/target/quarkus-app/app/ /deployments/app/
COPY --from=build --chown=185:185 /project/target/quarkus-app/quarkus/ /deployments/quarkus/
COPY --from=build --chown=185:185 /project/data/national/buscavet_estabelecimentos.csv /deployments/data/national/buscavet_estabelecimentos.csv
COPY --from=build --chown=185:185 /project/data/calibration/reports/calibration_by_municipality.csv /deployments/data/calibration/reports/calibration_by_municipality.csv

EXPOSE 8080
USER 185

HEALTHCHECK --interval=30s --timeout=5s --start-period=45s --retries=3 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080 && printf 'GET /q/health/live HTTP/1.1\\r\\nHost: localhost\\r\\nConnection: close\\r\\n\\r\\n' >&3 && grep -q '200 OK' <&3"]

ENTRYPOINT ["java", "-Dquarkus.http.host=0.0.0.0", "-Djava.util.logging.manager=org.jboss.logmanager.LogManager", "-jar", "/deployments/quarkus-run.jar"]
