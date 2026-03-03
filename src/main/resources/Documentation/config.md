@PLUGIN@ Configuration
======================

The configuration of the @PLUGIN@ plugin is done in the `gerrit.config` file
of the Gerrit server.

### Section plugin.@PLUGIN@

```
[plugin "@PLUGIN@"]
    adminEmail = admin@example.com
```

plugin.@PLUGIN@.adminEmail
:	Email address to which a security-alert notification is sent whenever a
	commit is pushed directly to `refs/meta/config` on any project.

	This setting is required. If not configured, the plugin logs a warning
	and no email is sent.

	By default unset.

### Section sendemail

The @PLUGIN@ plugin uses Gerrit's standard
[sendemail](../../../Documentation/config-gerrit.html#sendemail)
configuration for all outbound email. If `[sendemail]` is already configured
for Gerrit's own notifications, no additional setup is needed.

```
[sendemail]
    smtpServer     = smtp.example.com
    smtpServerPort = 587
    smtpEncryption = tls
    smtpUser       = sender@example.com
    smtpPass       = secret
    from           = Gerrit Audit <gerrit@example.com>
```

sendemail.smtpServer
:	Hostname or IP address of the outbound SMTP relay.

	By default `localhost`.

sendemail.smtpServerPort
:	TCP port of the SMTP relay.

	By default `25` for `none`, `465` for `ssl`, and `587` for `tls`.

sendemail.smtpEncryption
:	Transport-level encryption for the SMTP connection. Supported values:

	* `none`: Plain SMTP, no encryption.
	* `ssl`: SMTP over SSL.
	* `tls`: SMTP with STARTTLS.

	By default `none`.

sendemail.smtpUser
:	Username for SMTP authentication. Omit for open relays.

	By default unset.

sendemail.smtpPass
:	Password for SMTP authentication. Omit for open relays.

	By default unset.

sendemail.from
:	Envelope `From` address used for all outbound email.

	By default `gerrit@localhost`.
