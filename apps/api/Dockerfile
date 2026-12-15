# syntax=docker/dockerfile:1
# Journal Buddy API. Build from the repository root (the pnpm workspace):
#   docker build -f apps/api/Dockerfile -t journal-buddy-api .

ARG NODE_VERSION=24

FROM node:${NODE_VERSION}-alpine AS build
RUN npm install -g pnpm@11.22.0
WORKDIR /repo
COPY package.json pnpm-lock.yaml pnpm-workspace.yaml ./
COPY apps/api/package.json apps/api/
RUN pnpm install --frozen-lockfile --filter @journal-buddy/api
COPY apps/api apps/api
RUN pnpm --filter @journal-buddy/api run build \
 && pnpm --filter @journal-buddy/api deploy --prod --legacy /out \
 && cp -r apps/api/dist apps/api/drizzle /out/

FROM node:${NODE_VERSION}-alpine AS runtime
ENV NODE_ENV=production PORT=3000
WORKDIR /app
COPY --from=build --chown=node:node /out/package.json ./
COPY --from=build --chown=node:node /out/node_modules ./node_modules
COPY --from=build --chown=node:node /out/dist ./dist
COPY --from=build --chown=node:node /out/drizzle ./drizzle
USER node
EXPOSE 3000
# Apply pending migrations, then serve. exec hands PID 1 to node so SIGTERM reaches Nest's shutdown hooks.
CMD ["sh", "-c", "node dist/db/migrate.js && exec node dist/main.js"]
