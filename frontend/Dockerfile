# Multi-stage build for the HealthAI React frontend.
# Stage 1 builds static assets with Vite; stage 2 serves them with nginx (non-root friendly).

# ---------- Stage 1: build ----------
FROM node:26-alpine AS build
WORKDIR /app

# API base URL is baked into the bundle at build time. A relative path lets nginx proxy /api/.
ARG VITE_API_BASE_URL=/api/v1
ENV VITE_API_BASE_URL=${VITE_API_BASE_URL}

COPY package.json package-lock.json* ./
RUN if [ -f package-lock.json ]; then npm ci --no-audit --no-fund; else npm install --no-audit --no-fund; fi

COPY . .
RUN npm run build

# ---------- Stage 2: runtime ----------
FROM nginx:1.27-alpine AS runtime

# Port nginx listens on and the upstream for /api/ (overridable at runtime).
ENV NGINX_PORT=80 \
    BACKEND_URL=http://backend-java:8080

# The official image renders /etc/nginx/templates/*.template with envsubst into conf.d at startup.
COPY nginx.conf /etc/nginx/templates/default.conf.template
COPY security-headers.conf /etc/nginx/snippets/security-headers.conf
COPY --from=build /app/dist /usr/share/nginx/html

# Make nginx runnable as the unprivileged "nginx" user (uid 101):
# pid file in /tmp, writable cache/conf dirs. (Binding :80 as non-root works on Docker,
# which sets net.ipv4.ip_unprivileged_port_start=0; on Kubernetes set NGINX_PORT=8080 if needed.)
RUN sed -i 's,/var/run/nginx.pid,/tmp/nginx.pid,' /etc/nginx/nginx.conf \
 && rm -f /etc/nginx/conf.d/default.conf \
 && chown -R nginx:nginx /var/cache/nginx /etc/nginx/conf.d /usr/share/nginx/html \
 && touch /tmp/nginx.pid && chown nginx:nginx /tmp/nginx.pid

USER nginx
EXPOSE 80

HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 \
  CMD wget -qO- http://127.0.0.1:${NGINX_PORT}/healthz || exit 1

CMD ["nginx", "-g", "daemon off;"]
