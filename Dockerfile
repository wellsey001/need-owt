FROM node:22-alpine
WORKDIR /app/server
ENV NODE_ENV=production \
    PORT=42070 \
    DATA_DIR=/data
COPY shared /app/shared
COPY server/package.json ./
COPY server/src ./src
COPY server/web ./web
RUN mkdir -p /data
VOLUME /data
EXPOSE 42070
HEALTHCHECK --interval=30s --timeout=5s CMD wget -qO- http://127.0.0.1:42070/api/health || exit 1
CMD ["node", "--disable-warning=ExperimentalWarning", "src/index.js"]
