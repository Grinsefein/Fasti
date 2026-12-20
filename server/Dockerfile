FROM node:22-slim
WORKDIR /app
COPY package.json ./
RUN npm install --omit=dev
COPY src ./src
COPY public ./public
EXPOSE 8080
ENV PORT=8080
ENV DB_PATH=/data/chronoself.db
ENV ALLOW_REGISTRATION=true
VOLUME ["/data"]
CMD ["npm", "start"]
