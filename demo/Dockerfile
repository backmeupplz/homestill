FROM ghcr.io/home-assistant/home-assistant:2026.12.0@sha256:c9919da0a62f34530d1c640e15c4ec145e86360e22c30d6c55fb59304824f6b6
# Patch the base between Home Assistant releases: Alpine fixes, and a pip whose vendored urllib3/msgpack are fixed.
# The layer is cached per base digest: a Renovate bump re-runs it, otherwise deploy with no_cache for newer fixes.
RUN apk upgrade --no-cache && pip install --no-cache-dir --root-user-action=ignore "pip>=26.3"
# The stock demo cameras show frames from a copyrighted cartoon: drop them and serve public-domain photos instead.
RUN rm /usr/src/homeassistant/homeassistant/components/demo/demo_*
COPY camera.py /usr/src/homeassistant/homeassistant/components/demo/camera.py
COPY . /demo
ENV PYTHONMALLOC=mimalloc
ENTRYPOINT ["/bin/sh", "/demo/start.sh"]
