package com.eonmux.cadetcoder.testing;

import com.eonmux.cadetcoder.logging.LoggingConfiguration;
import com.eonmux.cadetcoder.ui.ConfiguredUi;
import com.eonmux.cadetcoder.ui.ThemedLogConsole;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

/**
 * Starts every test class from the process-wide state a run of the program starts from.
 *
 * <p>The loggers and the console are process-wide, and every test class shares one process, so
 * whatever one class's {@link TestServices} handed over -- a configuration, a session, who answers
 * a confirmation -- would otherwise still be in force for the next class, and a test would pass or
 * fail by which test ran before it. Before each top-level class, this puts both back as they are
 * before start-up and binds the console the program binds as it starts.</p>
 *
 * <p>Registered through {@code META-INF/services}, so the launcher applies it to every engine,
 * JUnit 4 classes included. The launcher calls it on one thread, before the class's own set-up.</p>
 */
public final class FreshProcessState implements TestExecutionListener {

    private TestPlan plan;

    @Override
    public void testPlanExecutionStarted(TestPlan testPlan) {
        plan = testPlan;
    }

    @Override
    public void executionStarted(TestIdentifier identifier) {
        if (isTopLevelClass(identifier)) {
            LoggingConfiguration.reset();
            ConfiguredUi.reset();
            LoggingConfiguration.bindConsole(new ThemedLogConsole());
        }
    }

    /** A class run by an engine directly, rather than a test, an engine or a nested class. */
    private boolean isTopLevelClass(TestIdentifier identifier) {
        return identifier.isContainer() && plan != null
               && plan.getParent(identifier)
                      .map(parent -> parent.getParentIdObject().isEmpty())
                      .orElse(false);
    }
}
