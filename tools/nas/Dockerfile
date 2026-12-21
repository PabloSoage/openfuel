# The archive's official history, from a machine in Spain (see README.md here).
FROM python:3.12-slim

RUN apt-get update \
 && apt-get install -y --no-install-recommends git openssh-client tzdata ca-certificates \
 && rm -rf /var/lib/apt/lists/*

# GitHub's published host key (docs.github.com, "GitHub's SSH key fingerprints"):
# strict checking, no trust on first use.
RUN mkdir -p /etc/openfuel \
 && echo "github.com ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl" \
      > /etc/openfuel/known_hosts

ENV TZ=Europe/Madrid PYTHONUNBUFFERED=1
COPY run.sh /usr/local/bin/openfuel-archive
RUN chmod +x /usr/local/bin/openfuel-archive
VOLUME /data
CMD ["openfuel-archive"]
