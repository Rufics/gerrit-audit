#!/bin/bash
# Thin wrapper around the official Gerrit image entrypoint.
#
# What the official /entrypoint.sh already does (so we don't):
#   - gerrit init --batch --install-all-plugins
#   - gerrit reindex
#   - writes container.javaOptions (--add-opens flags) into gerrit.config
#   - writes gerrit.canonicalWebUrl from $CANONICAL_WEB_URL
#   - starts Gerrit via /var/gerrit/bin/gerrit.sh run
#
# What we add on top:
#   - container.javaHome  (official init omits it; gerrit.sh refuses to start without it)
#   - auth.type = DEVELOPMENT_BECOME_ANY_ACCOUNT  (test convenience)
#   - sendemail.*  pointing to the MailHog container
#   - plugin.gerrit-audit.adminEmail
#   - copy the plugin JAR into place
set -euo pipefail

GERRIT_HOME=/var/gerrit
GERRIT_CONFIG="${GERRIT_HOME}/etc/gerrit.config"
PLUGIN_DIR="${GERRIT_HOME}/plugins"
PLUGIN_DST="${PLUGIN_DIR}/gerrit-audit.jar"

# ── 1. First-boot: delegate init entirely to the official entrypoint ──────────
# Calling /entrypoint.sh with the "init" argument makes it run
#   gerrit init + reindex + gerrit.config bootstrap
# and then EXIT without starting the daemon — giving us a window to configure.
if [ ! -d "${GERRIT_HOME}/git/All-Projects.git" ]; then
    echo ">>> [gerrit-audit] First boot — delegating to official Gerrit init..."
    /entrypoint.sh init
    echo ">>> [gerrit-audit] Official init complete."
fi

# ── 2. Apply plugin-specific settings on every start ─────────────────────────
echo ">>> [gerrit-audit] Applying plugin configuration..."

# container.javaHome — the official init writes container.javaOptions but NOT
# container.javaHome; gerrit.sh has no PATH fallback and refuses to start
# without it.  Detect the real path from the java binary already on PATH
# (same technique the image uses when baking its own gerrit.config).
_JAVA_BIN=$(readlink -f "$(which java)")
git config -f "${GERRIT_CONFIG}" container.javaHome "${_JAVA_BIN%/bin/java}"

# Keep canonical URL in sync with the env var (official init already sets it
# on first boot; we re-apply so it tracks $CANONICAL_WEB_URL on restarts too)
git config -f "${GERRIT_CONFIG}" gerrit.canonicalWebUrl \
    "${CANONICAL_WEB_URL:-http://localhost:8080}"

# Development auth — test only, NEVER production
git config -f "${GERRIT_CONFIG}" auth.type DEVELOPMENT_BECOME_ANY_ACCOUNT

# Outbound email → MailHog (no TLS, no auth)
git config -f "${GERRIT_CONFIG}" sendemail.smtpServer     "${SMTP_SERVER:-localhost}"
git config -f "${GERRIT_CONFIG}" sendemail.smtpServerPort "${SMTP_PORT:-25}"
git config -f "${GERRIT_CONFIG}" sendemail.smtpEncryption none
git config -f "${GERRIT_CONFIG}" sendemail.from           "Gerrit Audit <gerrit@localhost>"

# gerrit-audit plugin — admin alert recipient
git config -f "${GERRIT_CONFIG}" "plugin.gerrit-audit.adminEmail" \
    "${ADMIN_EMAIL:-admin@test.local}"

echo ">>> [gerrit-audit] Configuration applied."

# ── 3. Install plugin JAR on every start (rebuild = restart to deploy) ────────
mkdir -p "${PLUGIN_DIR}"

# /tmp/plugins is bind-mounted from ./build/libs
PLUGIN_SRC=$(find /tmp/plugins -maxdepth 1 -name "gerrit-audit-*.jar" \
             2>/dev/null | sort -V | tail -1)

if [ -n "${PLUGIN_SRC}" ]; then
    cp "${PLUGIN_SRC}" "${PLUGIN_DST}"
    echo ">>> [gerrit-audit] Plugin installed: $(basename "${PLUGIN_SRC}")"
else
    echo ">>> [gerrit-audit] WARNING: no gerrit-audit JAR found in /tmp/plugins/" >&2
    echo ">>> [gerrit-audit]          run './gradlew build' on the host first" >&2
fi

# ── 4. Start Gerrit via its own script ───────────────────────────────────────
# gerrit.sh reads container.javaOptions from gerrit.config (written by the
# official init above) so --add-opens flags are applied automatically — no
# need to set JAVA_OPTS or GERRIT_JAVA_FLAGS manually.
# "run" keeps the process in the foreground (unlike "start" which daemonises).
echo ">>> [gerrit-audit] Starting Gerrit..."
exec /var/gerrit/bin/gerrit.sh run
