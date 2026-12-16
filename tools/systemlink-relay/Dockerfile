FROM node:22-alpine

WORKDIR /app
COPY server.mjs ./

ENV HOST=0.0.0.0
ENV PORT=30740
EXPOSE 30740/udp

USER node
CMD ["node", "server.mjs"]
