FROM caddy:2-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0
# ponytail: drop once caddy:2-alpine is re-pushed with openssl >= 3.5.10 (#1399)
RUN apk upgrade --no-cache
COPY Caddyfile /etc/caddy/Caddyfile
COPY . /srv
RUN rm /srv/Dockerfile /srv/Caddyfile
