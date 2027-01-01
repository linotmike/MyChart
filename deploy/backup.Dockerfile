# The backup and monitor services: PostgreSQL tools, plus age (encryption), rclone (off-server copies) and curl
# (health checks and alert emails).
FROM postgres:16
RUN apt-get update \
 && apt-get install -y --no-install-recommends age rclone curl ca-certificates \
 && rm -rf /var/lib/apt/lists/*
