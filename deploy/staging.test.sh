#!/usr/bin/env bash
set -euo pipefail
command -v jq >/dev/null || { echo 'Install jq to test the deployment helper.' >&2; exit 1; }
source_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
work="$(mktemp -d "${TMPDIR:-/tmp}/mychart-staging-test.XXXXXX")"
trap 'find "$work" -depth -delete' EXIT
mkdir "$work/bin" "$work/deploy"
cp "$source_dir/staging.sh" "$source_dir/docker-compose.yml" "$source_dir/docker-compose.staging.yml" "$work/deploy/"
export CALLS="$work/calls" CONFIG_FILE="$work/config" REVIEWED=cccccccccccccccccccccccccccccccccccccccc
export PATH="$work/bin:$PATH"
cat >"$work/config" <<'EOF'
{"services":{"caddy":{"environment":{"MYCHART_DOMAIN":"test.example.test","MYCHART_STAGING_OWNER_USER":"owner","MYCHART_STAGING_COFOUNDER_USER":"cofounder","MYCHART_STAGING_OWNER_HASH":"$2a$14$synthetic-owner","MYCHART_STAGING_COFOUNDER_HASH":"$2a$14$synthetic-cofounder"}},"app":{"environment":{"SPRING_PROFILES_ACTIVE":"staging","MYCHART_TEST_LAB_ENABLED":"true","MYCHART_TEST_LAB_SEED_ON_START":"true","MYCHART_DEMO_SEED":"false","MYCHART_JOBS_ENABLED":"false","MYCHART_PAYMENTS_PROVIDER":"sandbox","MYCHART_SMS_PROVIDER":"log"}}}}
EOF
cat >"$work/bin/docker" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
printf '%s\n' "$*" >>"$CALLS"
if [[ "$1" == info || "$*" == *"compose version"* ]]; then exit 0; fi
if [[ "$1" == run ]]; then
  read -r password
  printf '$2a$14$synthetic-%s\n' "$(printf %s "$password" | openssl dgst -sha256 | awk '{print $NF}')"
elif [[ "$*" == *"config --format json"* ]]; then cat "$CONFIG_FILE"
elif [[ "$*" == *"build app"* && "${BUILD_FAIL:-0}" == 1 ]]; then exit 9
elif [[ "$*" == *"pg_dump"* ]]; then printf 'synthetic-dump\n'
elif [[ "$*" == *"pg_restore"* ]]; then cat >/dev/null
fi
EOF
cat >"$work/bin/git" <<'EOF'
#!/usr/bin/env bash
if [[ "$*" == *"rev-parse HEAD"* ]]; then echo "$REVIEWED"
elif [[ "${DIRTY:-0}" == 1 ]]; then echo ' M tracked-file'
fi
EOF
cat >"$work/bin/curl" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$*" >>"$CALLS"
if [[ "$*" == *"/api/v1/auth/csrf"* ]]; then printf '%s' "${OUTSIDER_STATUS:-401}"
else printf '{"status":"UP"}'; fi
EOF
cat >"$work/bin/flock" <<'EOF'
#!/usr/bin/env bash
exit "${LOCK_FAIL:-0}"
EOF
if [[ "$(uname -s)" == MINGW* ]]; then
  cat >"$work/bin/install" <<'EOF'
#!/usr/bin/env bash
[[ "$1" == -d && "$2" == -m && "$3" == 700 ]] || exit 1
mkdir -p -- "$4"
EOF
fi
chmod +x "$work/bin/"*
run() {
  if bash "$work/deploy/staging.sh" "$@" >"$work/output" 2>&1; then return 0; fi
  cat "$work/output" >&2
  return 1
}
expect_failure() {
  if run "$@"; then echo "Expected failure: $*" >&2; exit 1; fi
}
owner_password="$(printf 'o%.0s' {1..24})"
cofounder_password="$(printf 'c%.0s' {1..64})"
owner_gate='synthetic-owner-gate-password'
cofounder_gate='synthetic-cofounder-gate-password'
for invalid in "$(printf 's%.0s' {1..23})" "$(printf 'l%.0s' {1..65})"; do
  printf '%s\n' test.example.test owner@example.test cofounder@example.test "$invalid" | expect_failure init
  [[ ! -e "$work/deploy/.env" ]]
done
printf '%s\n' test.example.test owner@example.test cofounder@example.test \
  "$owner_password" "$owner_password" "$cofounder_password" "$cofounder_password" \
  "$owner_gate" "$owner_gate" "$cofounder_gate" "$cofounder_gate" | run init
grep -F "MYCHART_BOOTSTRAP_PASSWORD='$owner_password'" "$work/deploy/.env" >/dev/null
grep -F "MYCHART_STAGING_OWNER_HASH='\$2" "$work/deploy/.env" >/dev/null
! grep -F "$owner_gate" "$work/deploy/.env" >/dev/null
! grep -F "$owner_gate" "$CALLS" >/dev/null
before="$(openssl dgst -sha256 "$work/deploy/.env")"
expect_failure init
[[ "$(openssl dgst -sha256 "$work/deploy/.env")" == "$before" ]]
echo 'PASS: private initialization and no configuration overwrite'

: >"$CALLS"
expect_failure up wrong-ref
! grep -F 'build app' "$CALLS" >/dev/null
export DIRTY=1
expect_failure up "$REVIEWED"
unset DIRTY
! grep -F 'build app' "$CALLS" >/dev/null
export LOCK_FAIL=1
expect_failure up "$REVIEWED"
unset LOCK_FAIL
echo 'PASS: reviewed clean commit and exclusive operation required'

: >"$CALLS"
export BUILD_FAIL=1
expect_failure up "$REVIEWED"
unset BUILD_FAIL
! grep -F 'up -d' "$CALLS" >/dev/null
run up "$REVIEWED"
grep -F 'Private staging is ready' "$work/output" >/dev/null
grep -F -- '-p mychart-staging' "$CALLS" >/dev/null
export OUTSIDER_STATUS=200
expect_failure up "$REVIEWED"
unset OUTSIDER_STATUS
grep -F 'deny outsiders' "$work/output" >/dev/null
echo 'PASS: build-before-cutover and real gated readiness required'

key="$(grep '^MYCHART_TWO_STEP_KEY=' "$work/deploy/.env")"
run clear-bootstrap
[[ "$(grep '^MYCHART_TWO_STEP_KEY=' "$work/deploy/.env")" == "$key" ]]
[[ "$(grep -Ec '^MYCHART_BOOTSTRAP_(EMAIL|PASSWORD|COFOUNDER_EMAIL|COFOUNDER_PASSWORD)=$' "$work/deploy/.env")" == 4 ]]
grep -F 'up -d --no-deps app' "$CALLS" >/dev/null
run backup
[[ "$(find "$work/deploy/backups" -name 'manual-*.dump' -type f | wc -l)" == 1 ]]
[[ "$(find "$work/deploy/backups" -name '.manual.*' -type f | wc -l)" == 0 ]]
run stop
! grep -E 'down|--volumes' "$CALLS" >/dev/null
echo 'PASS: bootstrap cleanup, readable backup and non-destructive stop'
