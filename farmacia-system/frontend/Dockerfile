# Stage 1: Build produccion Vite + TypeScript
FROM node:20-alpine AS builder
WORKDIR /app

COPY package.json package-lock.json ./
RUN npm ci

COPY . .
RUN npm run build

# Stage 2: Nginx ligero con plantilla envsubst (soporta Docker local y nube)
FROM nginx:1.27-alpine
ENV PORT=80
ENV BACKEND_PROTOCOL=http
ENV BACKEND_HOST=backend:8080
ENV NGINX_ENTRYPOINT_LOCAL_RESOLVERS=1

COPY nginx.conf /etc/nginx/templates/default.conf.template
COPY --from=builder /app/dist /usr/share/nginx/html

EXPOSE 80
CMD ["nginx", "-g", "daemon off;"]
