ARG JAVA_IMAGE=eclipse-temurin:17-jre-noble@sha256:f6a19c1962bad247c71c7a265ea3bd4798a09791fd09b5b43ef91cca6c70902e
FROM maven:3.9.16-eclipse-temurin-17@sha256:1a352420f7aba21f5ad08df31bab55f74c013fb491f1ae8ab1dd7ff9ed698584 AS build
WORKDIR /build
COPY pom.xml ./
COPY src/main ./src/main
RUN mvn --batch-mode -DskipTests package

FROM ${JAVA_IMAGE} AS runtime-base
ENV TZ=Asia/Shanghai LANG=C.UTF-8 PYTHONUTF8=1 PYTHONUNBUFFERED=1 \
    PYTHONDONTWRITEBYTECODE=1 PIP_DISABLE_PIP_VERSION_CHECK=1
RUN apt-get update \
    && apt-get install -y --no-install-recommends python3 python3-venv curl tzdata ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 tradesim \
    && useradd --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin tradesim \
    && python3 -m venv /opt/venv
COPY scripts/market-data/requirements.txt /tmp/requirements.txt
RUN /opt/venv/bin/pip install --no-cache-dir -r /tmp/requirements.txt \
    && rm /tmp/requirements.txt
WORKDIR /app
COPY --chown=10001:10001 scripts/market-data/baostock_collector.py /app/scripts/market-data/
RUN mkdir -p /app/data/market-data /app/logs/market-data \
    && chown -R 10001:10001 /app
USER 10001:10001
EXPOSE 8080
STOPSIGNAL SIGTERM
HEALTHCHECK --interval=20s --timeout=8s --start-period=120s --retries=3 \
    CMD curl --fail --silent --max-time 7 http://127.0.0.1:8080/internal/health/readiness >/dev/null || exit 1
ENTRYPOINT ["java", "-jar", "/app/tradesim.jar"]

FROM runtime-base AS prebuilt
COPY --chown=10001:10001 target/tradesim-0.11.0.jar /app/tradesim.jar

FROM runtime-base AS runtime
COPY --from=build --chown=10001:10001 /build/target/tradesim-0.11.0.jar /app/tradesim.jar
