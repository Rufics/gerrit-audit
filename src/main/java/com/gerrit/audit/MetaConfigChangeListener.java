package com.gerrit.audit;

import com.google.gerrit.extensions.common.AccountInfo;
import com.google.gerrit.extensions.events.ChangeMergedListener;
import com.google.gerrit.extensions.events.GitReferenceUpdatedListener;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Detects direct pushes to {@code refs/meta/config} and fires a security alert.
 *
 * <h3>Why both listeners?</h3>
 * {@code GitReferenceUpdatedListener} fires for <em>every</em> ref update,
 * including updates that result from a change submitted through Gerrit's normal
 * code-review workflow.  Those legitimate submissions must not trigger an alert.
 *
 * <p>Gerrit's event pipeline guarantees that {@code GitReferenceUpdatedListener}
 * fires <em>before</em> {@code ChangeMergedListener} for the same submit
 * operation.  This class exploits that ordering:
 *
 * <ol>
 *   <li>On every {@code refs/meta/config} update, schedule an alert after a
 *       short delay ({@value #REVIEW_WINDOW_SECS} seconds).</li>
 *   <li>If {@code onChangeMerged} fires within that window for the same
 *       project, the update came from a reviewed submission → cancel the alert.
 *   </li>
 *   <li>If the window expires with no cancellation, it was a direct push →
 *       send the alert.</li>
 * </ol>
 */
@Singleton
public class MetaConfigChangeListener
        implements GitReferenceUpdatedListener, ChangeMergedListener {

    private static final Logger log =
            LoggerFactory.getLogger(MetaConfigChangeListener.class);

    private static final String REFS_META_CONFIG = "refs/meta/config";

    /**
     * How long to wait before sending the alert.
     * Must be long enough for {@code ChangeMergedListener} to fire after
     * {@code GitReferenceUpdatedListener} on the slowest expected system.
     */
    private static final long REVIEW_WINDOW_SECS = 5;

    private final AdminEmailNotifier emailNotifier;

    /** Pending alert futures keyed by "project:newSha". */
    private final ConcurrentMap<String, ScheduledFuture<?>> pendingAlerts =
            new ConcurrentHashMap<>();

    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "gerrit-audit-scheduler");
                t.setDaemon(true);
                return t;
            });

    @Inject
    MetaConfigChangeListener(AdminEmailNotifier emailNotifier) {
        this.emailNotifier = emailNotifier;
    }

    // ── GitReferenceUpdatedListener ───────────────────────────────────────────

    @Override
    public void onGitReferenceUpdated(GitReferenceUpdatedListener.Event event) {
        if (!REFS_META_CONFIG.equals(event.getRefName())) {
            return;
        }

        String project  = event.getProjectName();
        String oldSha   = event.getOldObjectId();
        String newSha   = event.getNewObjectId();
        String pushedBy = resolveUpdater(event);
        String key      = project + ":" + newSha;

        ScheduledFuture<?> future = scheduler.schedule(() -> {
            pendingAlerts.remove(key);
            log.warn("[gerrit-audit] SECURITY — direct push to refs/meta/config "
                    + "project={} pushedBy={} old={} new={}",
                    project, pushedBy, oldSha, newSha);
            emailNotifier.sendAlert(project, pushedBy, oldSha, newSha);
        }, REVIEW_WINDOW_SECS, TimeUnit.SECONDS);

        pendingAlerts.put(key, future);
    }

    // ── ChangeMergedListener ──────────────────────────────────────────────────

    @Override
    public void onChangeMerged(ChangeMergedListener.Event event) {
        // branch is stored as "refs/meta/config" (full path, not short name)
        if (!REFS_META_CONFIG.equals(event.getChange().branch)) {
            return;
        }

        // Cancel every pending alert for this project — the ref update was
        // caused by a legitimate code-review submission, not a direct push.
        String project = event.getChange().project;
        pendingAlerts.entrySet().removeIf(entry -> {
            if (entry.getKey().startsWith(project + ":")) {
                boolean cancelled = entry.getValue().cancel(false);
                if (cancelled) {
                    log.debug("[gerrit-audit] alert suppressed — "
                            + "refs/meta/config updated via reviewed submission "
                            + "project={}", project);
                }
                return cancelled;
            }
            return false;
        });
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static String resolveUpdater(GitReferenceUpdatedListener.Event event) {
        try {
            AccountInfo u = event.getUpdater();
            if (u == null) return "unknown (system/anonymous)";
            String name  = u.name     != null ? u.name     : "";
            String email = u.email    != null ? u.email    : "";
            String user  = u.username != null ? u.username : "";
            return String.format("%s <%s> [%s]", name, email, user).trim();
        } catch (Exception e) {
            return "unknown";
        }
    }
}
