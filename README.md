# gerrit-audit

A Gerrit plugin that **detects direct pushes to `refs/meta/config`** and sends
a security-alert email to the configured admin address.

Pushing directly to `refs/meta/config` bypasses the normal code-review
workflow and can silently modify project access rules, submit rules, label
definitions, and other security-critical settings. This plugin gives admins an
immediate notification so they can review and revert unauthorized changes.

---

## How it works

The plugin implements two Gerrit extension points in the **same singleton**:

| Listener | When it fires |
|---|---|
| `GitReferenceUpdatedListener` | Every ref update, including reviewed submissions |
| `ChangeMergedListener` | Only when a change is merged through code review |

Gerrit guarantees that `GitReferenceUpdatedListener` fires **before**
`ChangeMergedListener` for the same submit operation. The plugin uses this
ordering to distinguish a direct push from a reviewed submission:

1. On every `refs/meta/config` update, schedule an alert after a 5-second
   delay (`REVIEW_WINDOW_SECS`).
2. If `ChangeMergedListener` fires within that window for the same project,
   the update was a reviewed submission → **cancel the alert**.
3. If the window expires without cancellation, it was a direct push →
   **send the alert**.

This means **only** out-of-band pushes (not submitted through code review)
trigger the email notification.

### Flow diagram

```
git push origin refs/meta/config          git review + submit
           │                                       │
           ▼                                       ▼
  GitReferenceUpdatedListener          GitReferenceUpdatedListener
  schedules alert (T+5 s)             schedules alert (T+5 s)
                                                   │
                                       ChangeMergedListener (T+1 s)
                                       cancels alert ✓
           │
    5 s elapses — no cancel
           │
    WARN log + alert email ✓
```

---

## Requirements

| Requirement | Version |
|---|---|
| Java (build) | 21 (auto-downloaded via Foojay if absent) |
| Gradle | 8.9 (included wrapper) |
| Gerrit (runtime) | 3.12.3 |

---

## Build

```bash
./gradlew build

# Output:
#   build/libs/gerrit-audit-v1.0.0.jar
```

All plugin dependencies (`EmailSender`, `Address`, etc.) are provided by
Gerrit at runtime, so the JAR is small and contains only the plugin's own
classes. The Gradle wrapper auto-downloads JDK 21 via the Foojay toolchain
resolver if a JDK 21 is not already present on the host.

---

## Install

### Copy to plugin directory

```bash
cp build/libs/gerrit-audit-v1.0.0.jar $GERRIT_SITE/plugins/gerrit-audit.jar
```

Gerrit hot-reloads plugins automatically. You can also install online via SSH:

```bash
ssh -p 29418 admin@gerrit-host gerrit plugin install - --name gerrit-audit \
  < build/libs/gerrit-audit-v1.0.0.jar
```

### Configuration

Add the following to `$GERRIT_SITE/etc/gerrit.config`:

```ini
[plugin "gerrit-audit"]
    adminEmail = admin@example.com

[sendemail]
    smtpServer     = smtp.example.com
    smtpServerPort = 587
    smtpEncryption = tls
    smtpUser       = sender@example.com
    smtpPass       = secret
    from           = Gerrit Audit <gerrit@example.com>
```

`plugin.gerrit-audit.adminEmail` is **required**. Without it the plugin logs a
warning and no email is sent.

The `[sendemail]` section is Gerrit's standard outbound mail configuration. If
it is already set up for Gerrit's own notifications no additional changes are
needed.

Restart Gerrit (or reload the plugin) after editing `gerrit.config`.

---

## Sample alert email

```
Subject: [SECURITY ALERT] Direct push to refs/meta/config — my-project

SECURITY ALERT — Direct push to refs/meta/config
=================================================

A user has pushed directly to refs/meta/config, bypassing code review.
This may have changed project access rules or other security settings.

  Project  : my-project
  Pushed by: John Doe <john.doe@example.com> [jdoe]
  Old SHA-1: a1b2c3d4e5f6...
  New SHA-1: f6e5d4c3b2a1...

Please review the change immediately:
  git fetch <remote> refs/meta/config && git log FETCH_HEAD -p

--
Gerrit Audit Plugin
```

---

## Local test environment (Docker Compose)

The repository includes a Docker Compose setup that runs Gerrit 3.12.3 and
[MailHog](https://github.com/mailhog/MailHog) (an SMTP catch-all with a web
UI) side by side.

### Quick start

```bash
# 1. Build the plugin JAR
./gradlew build

# 2. Start Gerrit + MailHog (first run initialises the Gerrit site)
docker compose up --build

# 3. Open Gerrit  →  http://localhost:8080
#    (auth: DEVELOPMENT_BECOME_ANY_ACCOUNT — pick any user from the menu)

# 4. Open MailHog →  http://localhost:8025
```

### Trigger a test alert

```bash
# Clone All-Projects config ref
git clone "http://localhost:8080/a/All-Projects" all-projects --no-checkout
cd all-projects
git fetch origin refs/meta/config:refs/meta/config
git checkout refs/meta/config

# Edit something (e.g. project.config), commit, and push directly
echo "# test" >> project.config
git add project.config
git commit -m "test direct push"
git push origin HEAD:refs/meta/config
```

The alert email should appear in MailHog within a few seconds.

### Reset all data

```bash
docker compose down -v   # removes named volumes — full clean slate
```

### Docker Compose details

| Setting | Value |
|---|---|
| Gerrit HTTP | `http://localhost:8080` |
| Gerrit SSH | `localhost:29418` |
| MailHog web UI | `http://localhost:8025` |
| Auth mode | `DEVELOPMENT_BECOME_ANY_ACCOUNT` (test only) |
| Admin alert address | `admin@test.local` (caught by MailHog) |

**Volume strategy** — only `git/` and `etc/` sub-directories are mounted as
named volumes. The `bin/` directory (containing `gerrit.war`) is intentionally
left inside the image so that a version upgrade (new image) is never shadowed
by a stale WAR from a previous container run.

---

## Project layout

```
gerrit-audit/
├── build.gradle                              Gradle build + Shadow (fat-JAR)
├── settings.gradle                           Foojay toolchain resolver
├── gradlew / gradlew.bat                     Gradle wrapper (8.9)
├── docker-compose.yml                        Local test environment
├── docker/
│   ├── Dockerfile                            Extends gerritcodereview/gerrit:3.12.3
│   └── entrypoint.sh                         Init + config + plugin install wrapper
└── src/main/
    ├── java/com/gerrit/audit/
    │   ├── MetaConfigAuditModule.java        Guice module — registers both listeners
    │   ├── MetaConfigChangeListener.java     Dual-listener with delayed-alert logic
    │   └── AdminEmailNotifier.java           Reads gerrit.config + sends alert email
    └── resources/Documentation/
        ├── about.md                          Gerrit plugin about page
        └── config.md                         Gerrit plugin configuration reference
```

---

## Logging

Every detected direct push also writes a `WARN`-level entry in Gerrit's
`$GERRIT_SITE/logs/error_log`:

```
[gerrit-audit] SECURITY — direct push to refs/meta/config
project=my-project pushedBy=John Doe <john.doe@example.com> [jdoe]
old=a1b2c3d4 new=f6e5d4c3
```

Suppressed alerts (reviewed submissions) are logged at `INFO` level:

```
[gerrit-audit] alert suppressed — refs/meta/config updated via reviewed submission
project=my-project
```
