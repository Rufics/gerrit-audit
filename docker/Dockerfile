# Base image must match the gerrit-plugin-api version used in build.gradle
FROM gerritcodereview/gerrit:3.12.3

# Install our wrapper alongside the official /entrypoint.sh
# (different name so we can still call the original from inside our script)
USER root
COPY entrypoint.sh /audit-entrypoint.sh
RUN chmod +x /audit-entrypoint.sh

USER gerrit
ENTRYPOINT ["/audit-entrypoint.sh"]
