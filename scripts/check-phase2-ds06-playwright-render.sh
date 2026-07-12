#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
TOOLCHAIN_ROOT="${TEXTUS_TOOLCHAIN_RUNNER_ROOT:-${PROJECT_ROOT}/../textus-toolchain-runner}"
CNCF_RUNTIME_ROOT="${CNCF_RUNTIME_ROOT:-${PROJECT_ROOT}/../../dev2025/cloud-native-component-framework}"
SMOKE_ROOT="${PROJECT_ROOT}/target/cncf.d/phase2-ds06"
SMOKE_PROJECT="${SMOKE_ROOT}/project"
FIXTURE_DIR="${SCRIPT_DIR}/fixtures/phase2-dynamic-page"
FIXTURE_LOG="${SMOKE_ROOT}/fixture.log"
FIXTURE_PORT="${TEXTUS_SCRAPER_DS06_FIXTURE_PORT:-19648}"
FIXTURE_URL="http://127.0.0.1:${FIXTURE_PORT}/index.html"
DYNAMIC_FIXTURE_URL="http://host.docker.internal:${FIXTURE_PORT}/index.html"
TOOLCHAIN_IMAGE="${TEXTUS_TOOLCHAIN_IMAGE:-textus-toolchain:phase2-ds06}"
fixture_pid=""

cleanup() {
  if [[ -n "$fixture_pid" ]]; then
    kill "$fixture_pid" >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT INT TERM

assert_contains() {
  local value="$1"
  local expected="$2"
  local label="$3"
  if [[ "$value" != *"$expected"* ]]; then
    printf 'Expected %s to contain %s.\n%s\n' "$label" "$expected" "$value" >&2
    exit 1
  fi
}

assert_not_contains() {
  local value="$1"
  local unexpected="$2"
  local label="$3"
  if [[ "$value" == *"$unexpected"* ]]; then
    printf 'Expected %s not to contain %s.\n%s\n' "$label" "$unexpected" "$value" >&2
    exit 1
  fi
}

wait_for_fixture() {
  local index
  for ((index = 1; index <= 60; index++)); do
    if curl -fsS "$FIXTURE_URL" >/dev/null 2>&1; then
      return 0
    fi
    sleep 0.2
  done
  printf 'Dynamic fixture did not become ready.\n' >&2
  tail -50 "$FIXTURE_LOG" >&2 || true
  exit 1
}

run_cncf() {
  cncf \
    dev command \
    --project-dev "$SMOKE_PROJECT" \
    --no-project-classpath \
    --textus.assembly.descriptor="$SMOKE_PROJECT/src/main/car/assembly-descriptor.yaml" \
    --textus.toolchain-runner.docker.image "$TOOLCHAIN_IMAGE" \
    "$@"
}

mkdir -p "$SMOKE_PROJECT/conf/cncf" "$SMOKE_PROJECT/src/main/car" "$SMOKE_ROOT"
cat > "$SMOKE_PROJECT/conf/cncf/launcher.yaml" <<YAML
runtime:
  dev-dir: "$CNCF_RUNTIME_ROOT"
YAML
cat > "$SMOKE_PROJECT/src/main/car/assembly-descriptor.yaml" <<'YAML'
kind: assembly-descriptor
subsystem: textus-scraper-playwright-smoke
version: 0.1.0
components:
  - name: textus-scraper
    version: 0.1.0-SNAPSHOT
  - name: textus-toolchain-runner
    version: 0.2.0-SNAPSHOT
YAML
cat > "$SMOKE_PROJECT/project.yaml" <<'YAML'
project:
  name: textus-scraper
  title: Textus Scraper Playwright Smoke
  kind: car
  organization: org.textus
  scalaPackage: org.simplemodeling.textus.scraper
  component:
    name: textus-scraper
    className: Scraper
    displayName: Textus Scraper
    version: 0.1.0-SNAPSHOT
packaging:
  kind: car
YAML

printf 'Building local Playwright toolchain image...\n'
(cd "$TOOLCHAIN_ROOT" && docker build -q -t "$TOOLCHAIN_IMAGE" docker/textus-toolchain >/dev/null)

printf 'Publishing SNAPSHOT CARs to the normal local repository...\n'
(cd "$TOOLCHAIN_ROOT" && sbt --batch publishLocal)
(cd "$PROJECT_ROOT" && sbt --batch publishLocal)

python3 -m http.server "$FIXTURE_PORT" --bind 0.0.0.0 --directory "$FIXTURE_DIR" > "$FIXTURE_LOG" 2>&1 &
fixture_pid=$!
wait_for_fixture

printf 'Verifying static fetch does not execute fixture JavaScript...\n'
static_result="$(run_cncf scraper.scraping.fetch-page --url "$FIXTURE_URL")"
assert_contains "$static_result" "text: Loading..." "static FetchPage result"
assert_not_contains "$static_result" "text: Phase 2 Playwright rendered exhibition" "static FetchPage result"

printf 'Verifying dynamic render executes fixture JavaScript through ToolchainRunner...\n'
dynamic_result="$(run_cncf scraper.scraping.render-page \
  --url "$DYNAMIC_FIXTURE_URL" \
  --wait_until networkidle \
  --wait_for_selector '#dynamic-content' \
  --timeout_seconds 30 \
  --x-textus-debug-calltree true)"
assert_contains "$dynamic_result" "Phase 2 Playwright rendered exhibition" "dynamic RenderPage result"
assert_contains "$dynamic_result" "playwright" "dynamic RenderPage result"
assert_contains "$dynamic_result" "chromium" "dynamic RenderPage result"
assert_contains "$dynamic_result" "spi:toolchain-runner.renderWebPage" "dynamic RenderPage CallTree"
assert_not_contains "$dynamic_result" 'token=secret' "dynamic RenderPage CallTree"

printf 'Phase 2 DS-06 packaged Playwright rendering smoke passed.\n'
