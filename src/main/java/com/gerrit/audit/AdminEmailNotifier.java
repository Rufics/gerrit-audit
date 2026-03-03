package com.gerrit.audit;

import com.google.gerrit.entities.Address;
import com.google.gerrit.entities.EmailHeader;
import com.google.gerrit.server.config.GerritServerConfig;
import com.google.gerrit.server.mail.send.EmailSender;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import org.eclipse.jgit.lib.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Sends an email alert to the configured admin address whenever a direct push
 * to {@code refs/meta/config} is detected.
 *
 * <p>Delegates all SMTP transport to Gerrit's own {@link EmailSender}, which
 * reads the {@code [sendemail]} section of {@code gerrit.config} — no
 * duplicate SMTP configuration is needed in this plugin.
 *
 * <h3>Required gerrit.config snippet</h3>
 * <pre>
 * [plugin "gerrit-audit"]
 *     adminEmail = admin@example.com
 * </pre>
 */
@Singleton
public class AdminEmailNotifier {

    private static final Logger log =
            LoggerFactory.getLogger(AdminEmailNotifier.class);

    private static final String PLUGIN_NAME = "gerrit-audit";

    private final EmailSender emailSender;
    private final Config gerritConfig;

    @Inject
    AdminEmailNotifier(EmailSender emailSender,
                       @GerritServerConfig Config gerritConfig) {
        this.emailSender  = emailSender;
        this.gerritConfig = gerritConfig;
    }

    /**
     * Sends the security-alert email.
     *
     * @param project  Gerrit project name
     * @param pushedBy display string identifying the user who pushed
     * @param oldId    previous commit SHA-1 (all-zeros for new ref)
     * @param newId    new commit SHA-1
     */
    public void sendAlert(String project, String pushedBy,
                          String oldId, String newId) {
        String adminEmail = gerritConfig.getString("plugin", PLUGIN_NAME, "adminEmail");
        if (adminEmail == null || adminEmail.isBlank()) {
            log.error("[gerrit-audit] No admin email configured. "
                    + "Add adminEmail under [plugin \"{}\"] in gerrit.config.",
                    PLUGIN_NAME);
            return;
        }

        if (!emailSender.isEnabled()) {
            log.debug("[gerrit-audit] Email is disabled in Gerrit config "
                    + "— alert skipped for project {}", project);
            return;
        }

        Address from = resolveFromAddress();
        Address to   = Address.create(adminEmail);

        String subject = "[SECURITY ALERT] Direct push to refs/meta/config — " + project;

        Map<String, EmailHeader> headers = new LinkedHashMap<>();
        headers.put("From",    new EmailHeader.AddressList(from));
        headers.put("To",      new EmailHeader.AddressList(to));
        headers.put("Subject", new EmailHeader.StringEmailHeader(subject));
        headers.put("Date",    new EmailHeader.Date(java.time.Instant.now()));

        try {
            emailSender.send(from, Collections.singleton(to), headers,
                             buildBody(project, pushedBy, oldId, newId));
            log.debug("[gerrit-audit] Alert email sent to {} for project {}",
                     adminEmail, project);
        } catch (Exception e) {
            log.error("[gerrit-audit] Failed to send alert email to {}: {}",
                      adminEmail, e.getMessage(), e);
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    /** Reads {@code sendemail.from} from gerrit.config; falls back to a default. */
    private Address resolveFromAddress() {
        String fromCfg = gerritConfig.getString("sendemail", null, "from");
        if (fromCfg != null) {
            Address parsed = Address.tryParse(fromCfg);
            if (parsed != null) {
                return parsed;
            }
        }
        return Address.create("Gerrit Audit", "gerrit-audit@localhost");
    }

    private String buildBody(String project, String pushedBy,
                             String oldId, String newId) {
        String gerritUrl   = gerritConfig.getString("gerrit", null, "canonicalWebUrl");
        String projectUrl  = (gerritUrl != null && !gerritUrl.isBlank())
                ? gerritUrl.replaceAll("/$", "") + "/admin/repos/" + project
                : "(canonicalWebUrl not configured)";
        String oldSha      = oldId != null ? oldId : "N/A (new ref)";

        return """
                SECURITY ALERT \u2014 Direct push to refs/meta/config
                =================================================

                A user has pushed directly to refs/meta/config, bypassing code review.
                This may have changed project access rules or other security settings.

                  Project  : %s
                  URL      : %s
                  Pushed by: %s
                  Old SHA-1: %s
                  New SHA-1: %s

                Please review the change immediately:
                  git fetch <remote> refs/meta/config && git log FETCH_HEAD -p

                --\s
                Gerrit Audit Plugin""".formatted(project, projectUrl, pushedBy, oldSha, newId);
    }
}
