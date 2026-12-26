/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.util.List;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.apache.maven.AbstractMavenLifecycleParticipant;
import org.apache.maven.MavenExecutionException;
import org.apache.maven.execution.ExecutionListener;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.project.MavenProject;
import org.apache.maven.rtinfo.RuntimeInformation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The GlassBox build extension, active when the plugin is declared with {@code
 * <extensions>true</extensions>}.
 *
 * <ul>
 *   <li>It installs {@link OutputDirectorySwitch}, which shows the opened classes and the opened
 *       dependency copies to test compilation, Surefire and Failsafe only, for the duration of each
 *       of those mojo executions, and translates the JaCoCo execution data of those test runs to
 *       the original classes.
 *   <li>It adds the GlassBox javac plugin to the compiler plugin of every project that uses
 *       GlassBox, unless {@code javacPlugin} is {@code false}; with {@code allowGlassBoxInMain} it
 *       reports test API uses in main code as warnings (GB0212). A compiler plugin that compiles
 *       with another {@code compilerId}, such as {@code eclipse}, does not run it: that is logged
 *       as a warning on every build, because the compile-time rules are then off.
 *   <li>It binds {@code glassbox:policy} to {@code initialize} and {@code glassbox:fingerprint} to
 *       {@code process-sources} for every project that does not already bind them itself: the
 *       compiler plugin reads the policy file, and the before-compile snapshot {@link
 *       FingerprintMojo} describes is not missed just because a POM forgot to list a goal.
 *   <li>Once the requested goals name a default-lifecycle phase at or after {@code package}, where
 *       an archive could first be produced, it requires an execution of {@code glassbox:verify}
 *       that is neither bound to phase {@code none} nor skipped; {@code failOnLeak = false} accepts
 *       that risk and logs a warning instead (GB0602). It checks the binding only, not the phase: a
 *       build that stops before the phase {@code verify} runs in ({@code mvn package}, {@code mvn
 *       integration-test}), or a {@code verify} execution bound to an earlier phase, passes the
 *       check without ever being verified. A goal that names no such phase ({@code mvn clean},
 *       {@code validate}, ...) is left alone.
 *   <li>On Maven 4 with the concurrent builder ({@code -b concurrent}, however it is selected) it
 *       binds every {@code verify} execution without an explicit phase to {@code after:package}.
 *       That builder runs {@code install} and {@code deploy} without passing through the phase
 *       {@code verify}, so the default phase would let a leaking archive be installed unchecked, or
 *       run the check before any archive exists. An explicit phase that does not run after the
 *       archive is built is refused. Maven 3 and Maven 4's other builders are left as they are.
 *   <li>Once the requested goals name a phase at or after {@code test-compile}, it requires {@code
 *       glassbox:transform} to be bound to a real phase on some execution, because test
 *       compilation, Surefire and Failsafe need the opened classes it builds; an execution that is
 *       skipped counts as bound, the skip is then the POM's own decision.
 *   <li>Every build that runs GlassBox warns about a check the configuration turns off ({@code
 *       failOnLeak = false} on the plugin or a {@code verify} execution, GB0602; {@code
 *       allowGlassBoxInMain = true}, GB0212), also one that never reaches {@code glassbox:verify}.
 *   <li>A project whose every GlassBox execution resolves {@code skip} ({@code glassbox.skip}) to
 *       {@code true}, the way Maven resolves it for that execution's goals, is left alone; that is
 *       logged as a warning, because it turns off the leak check too.
 * </ul>
 */
@Named("glassbox")
@Singleton
public class GlassBoxExtension extends AbstractMavenLifecycleParticipant {

  private static final Logger LOG = LoggerFactory.getLogger(GlassBoxExtension.class);

  /** Plugin key of the GlassBox Maven plugin. */
  static final String PLUGIN_KEY = "com.macstab.glassbox:glassbox-maven-plugin";

  /** Id of Maven 4's concurrent builder ({@code -b concurrent}). */
  private static final String CONCURRENT_BUILDER = "concurrent";

  private final RuntimeInformation runtime;

  /**
   * Creates the extension; Maven instantiates it.
   *
   * @param runtime tells the version of the running Maven
   */
  @Inject
  public GlassBoxExtension(RuntimeInformation runtime) {
    this.runtime = runtime;
  }

  @Override
  public void afterProjectsRead(MavenSession session) throws MavenExecutionException {
    boolean used = false;
    RequestedPhases requested = RequestedPhases.of(session);
    boolean verifyMustBeBound = requested.mayBuildArchive(isMaven4());
    boolean transformMustBeBound = requested.mayCompileTests();
    boolean concurrent = isMaven4ConcurrentBuild(session);
    boolean rebound = false;
    for (MavenProject project : session.getProjects()) {
      Plugin plugin = project.getPlugin(PLUGIN_KEY);
      if (plugin == null) {
        continue;
      }
      if (Settings.skip(session, project, plugin)) {
        project.setContextValue(ContextKeys.SKIPPED, Boolean.TRUE);
        LOG.warn(
            "GlassBox: skipped for {} (glassbox.skip = true); its leak check does not run either.",
            project.getArtifactId());
        continue;
      }
      used = true;
      project.setContextValue(ContextKeys.ACTIVE, Boolean.TRUE);
      boolean allowMain = Settings.allowGlassBoxInMain(session, project, plugin);
      if (Settings.failOnLeakOffAnywhere(session, project, plugin)) {
        DisabledChecks.warnOnce(project, DisabledChecks.LEAK_CHECK, LOG::warn);
      }
      if (allowMain) {
        DisabledChecks.warnOnce(project, DisabledChecks.TEST_API_CHECK, LOG::warn);
      }
      if (concurrent) {
        project.setContextValue(ContextKeys.CONCURRENT_SESSION, Boolean.TRUE);
      }
      BindingGuard.addExecutionIfUnbound(project, plugin, "policy", "initialize");
      BindingGuard.addExecutionIfUnbound(project, plugin, "fingerprint", "process-sources");
      if (concurrent) {
        rebound |= BindingGuard.bindVerifyAfterPackage(session, project, plugin, verifyMustBeBound);
      }
      // A pom packaging project (a parent that only declares the plugin for its modules) compiles
      // no tests and builds no archive of its own, so it has nothing to bind either goal to.
      boolean buildsCode = !"pom".equals(project.getPackaging());
      if (transformMustBeBound && buildsCode) {
        BindingGuard.checkTransformBinding(project, plugin);
      }
      if (verifyMustBeBound && buildsCode) {
        BindingGuard.checkVerifyBinding(session, project, plugin);
      }
      if (concurrent && requested.mayRunIntegrationTests()) {
        BindingGuard.checkFailsafeBinding(session, project);
      }
      if (Settings.javacPlugin(session, project, plugin)) {
        JavacPluginInjector.inject(
            project,
            plugin.getVersion(),
            allowMain,
            Settings.requiresUntil(plugin) ? project.getVersion() : null);
        List<String> otherCompilers = JavacPluginInjector.otherCompilers(session, project);
        if (!otherCompilers.isEmpty()) {
          LOG.warn(
              "GlassBox: {} compiles with compilerId {}, which does not run javac plug-ins: the"
                  + " compile-time rules are not checked, among them test access (GB0201, GB0202),"
                  + " GlassBox in the main code (GB0212, still checked in the archives by"
                  + " glassbox:verify) and the required audit data (GB0108). Compile with javac,"
                  + " the default compilerId, to check them.",
              project.getArtifactId(),
              String.join(", ", otherCompilers));
        }
      }
    }
    if (rebound) {
      LOG.info(
          "GlassBox: Maven 4 concurrent builder: leak check bound to {}",
          BindingGuard.AFTER_PACKAGE);
    }
    if (used) {
      ExecutionListener current = session.getRequest().getExecutionListener();
      if (!(current instanceof OutputDirectorySwitch)) {
        session.getRequest().setExecutionListener(new OutputDirectorySwitch(current));
      }
    }
  }

  /**
   * @return whether this is Maven 4 and its concurrent builder was selected
   */
  private boolean isMaven4ConcurrentBuild(MavenSession session) {
    // The concurrent builder is Maven 4's; Maven 3 only knows builders of the same id if an
    // extension adds one, which says nothing about where the phase verify runs.
    return isMaven4() && CONCURRENT_BUILDER.equals(session.getRequest().getBuilderId());
  }

  private boolean isMaven4() {
    return isMaven4(runtime.getMavenVersion());
  }

  /**
   * @return whether {@code version}, such as {@code 4.0.0-rc-7}, belongs to Maven 4 or later
   */
  static boolean isMaven4(String version) {
    if (version == null) {
      return false;
    }
    int end = 0;
    while (end < version.length() && Character.isDigit(version.charAt(end))) {
      end++;
    }
    return end > 0 && Integer.parseInt(version.substring(0, end)) >= 4;
  }
}
