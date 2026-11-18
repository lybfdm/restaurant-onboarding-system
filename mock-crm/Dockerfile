FROM node:22-alpine
WORKDIR /crm
COPY . .
EXPOSE 4010
ENTRYPOINT ["node", "server.mjs", "--host", "0.0.0.0", "--port", "4010"]
