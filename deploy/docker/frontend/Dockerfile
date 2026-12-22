ARG NGINX_IMAGE=nginx:1.30.9-alpine@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce
FROM node:22-alpine@sha256:83d923b3c7447fd998cbada9d918d67f64efc7375a104f4ce681f0e8cd496400 AS build
ENV NPM_CONFIG_AUDIT=false NPM_CONFIG_FUND=false
WORKDIR /build
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/index.html frontend/vite.config.js ./
COPY frontend/src ./src
COPY frontend/public ./public
RUN npm run build

FROM ${NGINX_IMAGE} AS runtime-base
ENV TZ=Asia/Shanghai
COPY deploy/docker/frontend/nginx.conf /etc/nginx/nginx.conf
RUN rm -f /etc/nginx/conf.d/default.conf
EXPOSE 8080
HEALTHCHECK --interval=20s --timeout=5s --retries=3 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/healthz || exit 1

FROM runtime-base AS prebuilt
COPY frontend/dist/ /usr/share/nginx/html/

FROM runtime-base AS runtime
COPY --from=build /build/dist/ /usr/share/nginx/html/
