FROM node:24-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
# Vite는 빌드할 때 주소를 번들에 넣는다. 브라우저가 호출하므로 컨테이너 이름이 아니라 호스트 주소를 쓴다.
ARG VITE_API_BASE_URL=http://localhost:8080
ENV VITE_API_BASE_URL=$VITE_API_BASE_URL
ARG VITE_MODE=production
RUN npm run build -- --mode "$VITE_MODE"

FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
