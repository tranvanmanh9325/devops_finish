FROM node:26-alpine
WORKDIR /app
ENV NODE_ENV=production
COPY package.json package-lock.json ./
RUN npm ci --omit=dev
COPY src src
USER node
ENTRYPOINT ["node", "--max-old-space-size=96", "src/main.ts"]
