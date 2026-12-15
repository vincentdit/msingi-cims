FROM node:22-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
# b379: npm's download cache stays between builds
RUN --mount=type=cache,id=cims-npm,target=/root/.npm npm ci --no-audit --no-fund --fetch-timeout=120000 --fetch-retries=5
COPY . .
RUN npm run build

# run as the unprivileged nginx user (Trivy DS002): this image listens on 8080 instead of 80
FROM nginxinc/nginx-unprivileged:1.29-alpine
# nginx mainline (1.29): security fixes reach it first; Alpine packages to their latest fixes at every build
USER root
RUN apk upgrade --no-cache
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/dist /usr/share/nginx/html
# the base image already runs as nginx (uid 101); stated here so scanners and readers can see it
USER 101
EXPOSE 8080
