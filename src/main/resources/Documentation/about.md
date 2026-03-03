The @PLUGIN@ plugin sends a security-alert email to a configured administrator
address whenever a commit is pushed directly to `refs/meta/config` on any
project.

A direct push to `refs/meta/config` bypasses Gerrit's code-review workflow and
can silently modify project-level access rules, submit strategies, label
definitions, and other security-sensitive configuration.

See the [configuration documentation](config.md) for setup instructions.
