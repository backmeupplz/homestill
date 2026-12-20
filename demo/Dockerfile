FROM ghcr.io/home-assistant/home-assistant:2026.12.3@sha256:fa89e5dd48140095bf5294949a4c8fdf5fd1bcf25bd2ef5b94638a68a140bbae
# Patch the base between Home Assistant releases: Alpine fixes, and a pip whose vendored urllib3/msgpack are fixed.
# The layer is cached per base digest: a Renovate bump re-runs it, otherwise deploy with no_cache for newer fixes.
RUN apk upgrade --no-cache && pip install --no-cache-dir --root-user-action=ignore "pip>=26.3"
# The stock demo cameras show frames from a copyrighted cartoon: drop them and serve public-domain photos instead.
RUN rm /usr/src/homeassistant/homeassistant/components/demo/demo_*
COPY camera.py /usr/src/homeassistant/homeassistant/components/demo/camera.py
COPY . /demo
ENV PYTHONMALLOC=mimalloc
ENTRYPOINT ["/bin/sh", "/demo/start.sh"]
