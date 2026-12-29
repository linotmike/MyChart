#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C
umask 077

deploy_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
repo_dir="$(cd -- "$deploy_dir/.." && pwd)"
env_file="$deploy_dir/.env"
temporary=""
trap 'if [[ -n "$temporary" ]]; then rm -f -- "$temporary"; fi' EXIT
die() { printf 'Error: %s\n' "$*" >&2; exit 1; }
compose() {
  docker compose --project-directory "$deploy_dir" --env-file "$env_file" -p mychart-staging \
    -f "$deploy_dir/docker-compose.yml" -f "$deploy_dir/docker-compose.staging.yml" "$@"
}
usage() {
  printf '%s\n' \
    'Usage: bash deploy/staging.sh init|up <full-reviewed-commit>|status|logs|backup|clear-bootstrap|stop' \
    'init prompts privately and creates .env; it never overwrites an existing configuration.' \
    'up requires the exact checked-out, clean, reviewed commit and verifies gated HTTPS readiness.' \
    'clear-bootstrap removes first-start credentials and recreates only MyChart.' \
    'stop stops only this staging project and preserves all volumes. See docs/STAGING.md.'
}

command="${1:-help}"
if [[ "$command" == help || "$command" == --help ]]; then usage; exit 0; fi
case "$command" in init|up|status|logs|backup|clear-bootstrap|stop) ;; *) usage; exit 1 ;; esac
for tool in docker git curl openssl jq flock; do
  command -v "$tool" >/dev/null || die "Install $tool first; see docs/STAGING.md."
done
docker info >/dev/null || die "Docker is unavailable. Run with sudo or fix your Docker permissions."
docker compose version >/dev/null || die "Install Docker Compose v2."
exec 9>"$deploy_dir/.staging.lock"
flock -n 9 || die "Another staging operation is running."

domain_pattern='^([A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?\.)+[A-Za-z]{2,63}$'
email_pattern='^[A-Za-z0-9._%+-]+@([A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?\.)+[A-Za-z]{2,63}$'

password_prompt() {
  local name="$1" label="$2" value repeated
  read -r -s -p "$label (nonempty, up to 64 printable ASCII characters): " value
  printf '\n'
  [[ -n "$value" && ${#value} -le 64 && "$value" =~ ^[[:graph:]]+$ \
      && "$value" != *"'"* && "$value" != *'\'* ]] \
    || die "Use a nonempty password of up to 64 printable ASCII characters, without spaces, single quotes or backslashes."
  read -r -s -p "Repeat $label: " repeated
  printf '\n'
  [[ "$value" == "$repeated" ]] || die "Passwords did not match."
  printf -v "$name" '%s' "$value"
}

initialize() {
  [[ ! -e "$env_file" ]] || die ".env already exists; edit it privately instead of running init again."
  printf '%s\n' 'Warning: private synthetic staging permits short passwords. Strong passwords are still recommended for this internet-facing site.'
  local domain owner_email cofounder_email owner_password cofounder_password owner_gate cofounder_gate
  local owner_hash cofounder_hash key db_super db_owner db_app
  read -r -p 'Public staging DNS name (no https:// or port): ' domain
  [[ "$domain" =~ $domain_pattern ]] || die "Enter a DNS hostname such as test.yourdomain.com."
  read -r -p 'Your MyChart administrator email: ' owner_email
  read -r -p "Your co-founder's MyChart administrator email: " cofounder_email
  owner_email="${owner_email,,}"
  cofounder_email="${cofounder_email,,}"
  [[ "$owner_email" =~ $email_pattern && "$cofounder_email" =~ $email_pattern \
      && "$owner_email" != "$cofounder_email" ]] || die "Supply two distinct, valid ASCII email addresses."
  password_prompt owner_password 'Your MyChart password'
  password_prompt cofounder_password "Your co-founder's MyChart password"
  password_prompt owner_gate 'Browser-gate password for username owner'
  password_prompt cofounder_gate 'Browser-gate password for username cofounder'
  local passwords=("$owner_password" "$cofounder_password" "$owner_gate" "$cofounder_gate") i j
  for ((i=0; i<4; i++)); do
    for ((j=i+1; j<4; j++)); do
      [[ "${passwords[i]}" != "${passwords[j]}" ]] || die "Use four different passwords."
    done
  done
  # Stdin keeps gate passwords out of process arguments and the generated configuration.
  owner_hash="$(printf '%s\n' "$owner_gate" | docker run --rm -i caddy:2 caddy hash-password --algorithm bcrypt)"
  cofounder_hash="$(printf '%s\n' "$cofounder_gate" | docker run --rm -i caddy:2 caddy hash-password --algorithm bcrypt)"
  [[ "$owner_hash" == '$2'* && "$cofounder_hash" == '$2'* ]] || die "Caddy did not return bcrypt hashes."
  key="$(openssl rand -base64 32)"
  db_super="$(openssl rand -hex 32)"
  db_owner="$(openssl rand -hex 32)"
  db_app="$(openssl rand -hex 32)"
  temporary="$(mktemp "$deploy_dir/.env.init.XXXXXX")"
  cat >"$temporary" <<EOF
MYCHART_PROFILE=staging
MYCHART_DOMAIN=$domain
MYCHART_FRONTEND_URL=https://$domain
MYCHART_DB_SUPERUSER=postgres
MYCHART_DB_SUPERUSER_PASSWORD='$db_super'
MYCHART_DB_OWNER_USER=mychart_owner
MYCHART_DB_OWNER_PASSWORD='$db_owner'
MYCHART_DB_APP_USER=mychart_app
MYCHART_DB_APP_PASSWORD='$db_app'
MYCHART_TWO_STEP_KEY='$key'
MYCHART_TWO_STEP_REQUIRED_ROLES=PROVIDER,STAFF,PLATFORM_ADMIN
MYCHART_PAYMENTS_PROVIDER=sandbox
MYCHART_SMS_PROVIDER=log
MYCHART_DEMO_SEED=false
MYCHART_TEST_LAB_ENABLED=true
MYCHART_TEST_LAB_SEED_ON_START=true
MYCHART_JOBS_ENABLED=false
MYCHART_BOOTSTRAP_EMAIL='$owner_email'
MYCHART_BOOTSTRAP_PASSWORD='$owner_password'
MYCHART_BOOTSTRAP_COFOUNDER_EMAIL='$cofounder_email'
MYCHART_BOOTSTRAP_COFOUNDER_PASSWORD='$cofounder_password'
MYCHART_STAGING_OWNER_USER=owner
MYCHART_STAGING_OWNER_HASH='$owner_hash'
MYCHART_STAGING_COFOUNDER_USER=cofounder
MYCHART_STAGING_COFOUNDER_HASH='$cofounder_hash'
BACKUP_KEEP_DAYS=14
EOF
  ln "$temporary" "$env_file" || die "Could not create .env without overwriting it."
  rm -- "$temporary"
  temporary=""
  printf '%s\n' 'Created private deploy/.env. Back it up encrypted, with the MFA key stored separately.' \
    'Browser-gate usernames: owner and cofounder. MyChart uses the two emails/passwords you entered.' \
    'After BOTH administrators enroll MFA and save recovery codes, run clear-bootstrap before any restart.'
}

configuration() {
  [[ -f "$env_file" ]] || die "Run init first, or privately create deploy/.env from the example."
  local config owner_hash cofounder_hash
  config="$(compose config --format json)"
  domain="$(jq -er '.services.caddy.environment.MYCHART_DOMAIN' <<<"$config")"
  owner_user="$(jq -er '.services.caddy.environment.MYCHART_STAGING_OWNER_USER' <<<"$config")"
  cofounder_user="$(jq -er '.services.caddy.environment.MYCHART_STAGING_COFOUNDER_USER' <<<"$config")"
  owner_hash="$(jq -er '.services.caddy.environment.MYCHART_STAGING_OWNER_HASH' <<<"$config")"
  cofounder_hash="$(jq -er '.services.caddy.environment.MYCHART_STAGING_COFOUNDER_HASH' <<<"$config")"
  [[ "$domain" =~ $domain_pattern ]] || die "MYCHART_DOMAIN must be a public DNS hostname without a scheme or port."
  [[ "$owner_user" =~ ^[A-Za-z0-9_-]+$ && "$cofounder_user" =~ ^[A-Za-z0-9_-]+$ \
      && "$owner_user" != "$cofounder_user" ]] || die "Use two distinct browser-gate usernames."
  [[ "$owner_hash" == '$2'* && "$cofounder_hash" == '$2'* && "$owner_hash" != "$cofounder_hash" ]] \
    || die "Supply two different bcrypt browser-gate hashes."
  jq -e '.services.app.environment | .SPRING_PROFILES_ACTIVE == "staging"
    and .MYCHART_TEST_LAB_ENABLED == "true" and .MYCHART_TEST_LAB_SEED_ON_START == "true"
    and .MYCHART_DEMO_SEED == "false" and .MYCHART_JOBS_ENABLED == "false"
    and .MYCHART_PAYMENTS_PROVIDER == "sandbox" and .MYCHART_SMS_PROVIDER == "log"' \
    <<<"$config" >/dev/null || die "The effective configuration is not the synthetic private-staging stack."
}

readiness() {
  local code response
  code="$(curl --silent --show-error --retry 20 --retry-delay 3 --retry-connrefused --retry-all-errors \
    --retry-max-time 180 --connect-timeout 10 --max-time 20 --output /dev/null --write-out '%{http_code}' \
    "https://$domain/api/v1/auth/csrf")"
  [[ "$code" == 401 ]] || die "The public site did not deny outsiders with HTTP 401 (got $code)."
  printf 'Checking private HTTPS readiness; enter the browser-gate password for %s when curl prompts.\n' "$owner_user"
  response="$(curl --fail --silent --show-error --retry 20 --retry-delay 3 --retry-connrefused --retry-all-errors \
    --retry-max-time 180 --connect-timeout 10 --max-time 20 --user "$owner_user" \
    "https://$domain/actuator/health/readiness")"
  jq -e '.status == "UP"' <<<"$response" >/dev/null || die "MyChart did not report readiness UP."
  printf 'Private staging is ready: https://%s\n' "$domain"
}

if [[ "$command" == init ]]; then initialize; configuration; exit 0; fi
configuration
case "$command" in
  up)
    reviewed="${2:-}"
    [[ "$reviewed" =~ ^[0-9a-f]{40}$ ]] || die "Supply the full 40-character reviewed commit."
    [[ "$(git -C "$repo_dir" rev-parse HEAD)" == "$reviewed" ]] || die "Check out the reviewed commit first."
    [[ -z "$(git -C "$repo_dir" status --porcelain --untracked-files=no)" ]] || die "Tracked files have uncommitted changes."
    compose build app
    compose up -d --wait --wait-timeout 240
    readiness
    ;;
  status) compose ps ;;
  logs) compose logs --tail 150 app caddy ;;
  backup)
    install -d -m 700 "$deploy_dir/backups"
    backup="$deploy_dir/backups/manual-$(date -u +%Y%m%dT%H%M%SZ)-$$.dump"
    temporary="$(mktemp "$deploy_dir/backups/.manual.XXXXXX")"
    compose exec -T backup pg_dump --format=custom --no-owner >"$temporary" \
      || die "Database backup failed; no completed backup was saved."
    compose exec -T backup pg_restore --list <"$temporary" >/dev/null \
      || die "The backup archive could not be read."
    mv -- "$temporary" "$backup"
    temporary=""
    printf 'Readable database archive saved: %s\n' "$backup"
    printf '%s\n' 'Copy it off-server encrypted, back up .env/key separately, and verify a restore in a scratch stack.'
    ;;
  clear-bootstrap)
    temporary="$(mktemp "$deploy_dir/.env.clear.XXXXXX")"
    awk '/^MYCHART_BOOTSTRAP_(EMAIL|PASSWORD|COFOUNDER_EMAIL|COFOUNDER_PASSWORD)=/ {
      sub(/=.*/, "=")
    } { print }' "$env_file" >"$temporary"
    mv -- "$temporary" "$env_file"
    temporary=""
    compose up -d --no-deps app
    readiness
    ;;
  stop)
    compose stop
    printf '%s\n' 'Only mychart-staging was stopped. Containers, database and other volumes were preserved.'
    ;;
esac
