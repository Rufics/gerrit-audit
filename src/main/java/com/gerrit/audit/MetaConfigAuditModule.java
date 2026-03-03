package com.gerrit.audit;

import com.google.gerrit.extensions.events.ChangeMergedListener;
import com.google.gerrit.extensions.events.GitReferenceUpdatedListener;
import com.google.gerrit.extensions.registration.DynamicSet;
import com.google.inject.AbstractModule;

/**
 * Guice module that wires the plugin into Gerrit's extension points.
 *
 * Gerrit discovers this class via the MANIFEST.MF entry:
 *   Gerrit-Module: com.gerrit.audit.MetaConfigAuditModule
 *
 * Both extension points are bound to the same @Singleton class so that
 * MetaConfigChangeListener can correlate ref-update and change-merged events
 * to suppress alerts for legitimate code-review submissions.
 */
public class MetaConfigAuditModule extends AbstractModule {

    @Override
    protected void configure() {
        DynamicSet.bind(binder(), GitReferenceUpdatedListener.class)
                  .to(MetaConfigChangeListener.class);

        DynamicSet.bind(binder(), ChangeMergedListener.class)
                  .to(MetaConfigChangeListener.class);
    }
}
