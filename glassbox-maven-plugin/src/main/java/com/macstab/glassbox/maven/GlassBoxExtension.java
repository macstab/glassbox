/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.apache.maven.AbstractMavenLifecycleParticipant;
import org.apache.maven.MavenExecutionException;
import org.apache.maven.execution.ExecutionListener;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;
import org.apache.maven.rtinfo.RuntimeInformation;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.macstab.glassbox.rules.RuleId;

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
 *       reports test API uses in main code as warnings (GB0212).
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
 *   <li>A project with {@code skip} set ({@code glassbox.skip}) is left alone; that is logged as a
 *       warning, because it turns off the leak check too.
 * </ul>
 */
@Named("glassbox")
@Singleton
public class GlassBoxExtension extends AbstractMavenLifecycleParticipant {

  private static final Logger LOG = LoggerFactory.getLogger(GlassBoxExtension.class);

  /** Plugin key of the GlassBox Maven plugin. */
  static final String PLUGIN_KEY = "com.macstab.glassbox:glassbox-maven-plugin";

  /** Project context key: the extension is active for this project. */
  static final String ACTIVE = "glassbox.extension.active";

  /** Project context key: absolute path of the opened classes, set by {@link TransformMojo}. */
  static final String OPENED_CLASSES = "glassbox.openedClasses";

  /**
   * Project context key: the fingerprint {@link FingerprintMojo} computed in this build, read by
   * {@link TransformMojo} instead of recomputing one of its own; absent if {@code fingerprint} did
   * not run in this build (goal not bound, an inactive profile, or a skipped execution).
   */
  static final String FINGERPRINT = "glassbox.fingerprint";

  /**
   * Project context key: the dependency files replaced by opened copies, original to copy, both
   * absolute; set by {@link TransformMojo}.
   */
  static final String REPLACED_ENTRIES = "glassbox.replacedEntries";

  /**
   * Project context key: absolute path of the opened dependency copies, with the opened classes and
   * their originals in {@code opened/} and {@code original/}; set by {@link TransformMojo}.
   */
  static final String LIBRARIES = "glassbox.libraries";

  /**
   * Project context key: {@code glassbox:transform} ran in this build but skipped itself (its own
   * {@code skip}, literal or resolved from an expression, possibly only on that execution); set by
   * {@link TransformMojo}. {@link OutputDirectorySwitch} then stays silent instead of reporting
   * that transform never ran.
   */
  static final String TRANSFORM_SKIPPED = "glassbox.transform.skipped";

  /**
   * Project context key: why the JaCoCo execution data of a test run of this project could not be
   * translated (reasons joined by a newline); set by {@link CoverageTranslation}, reported by
   * {@link VerifyMojo} as a failure of this project, so the failure respects {@code --fail-at-end}
   * and fires the project's failure event, which a listener could not do by throwing.
   */
  static final String COVERAGE_FAILURE = "glassbox.coverage.failure";

  /**
   * Project context key: the session uses Maven 4's concurrent builder; set with {@link #ACTIVE}
   * and read by {@link CoverageTranslation} to explain what it can only know from the builder.
   */
  static final String CONCURRENT_SESSION = "glassbox.concurrentBuilder";

  /**
   * Project context key: {@link VerifyMojo} has run for this project. A coverage translation
   * failure that follows (Failsafe's {@code integration-test}, after the concurrent builder's
   * {@code after:package} leak check) can no longer fail the build and is logged as such.
   */
  static final String VERIFIED = "glassbox.verify.ran";

  /** Phase the concurrent builder runs the leak check in: after the archives are built. */
  private static final String AFTER_PACKAGE = "after:package";

  /** Plugin key of Failsafe. */
  private static final String FAILSAFE_KEY = "org.apache.maven.plugins:maven-failsafe-plugin";

  /** Phases under which the concurrent builder runs Failsafe after the tests are compiled. */
  private static final Set<String> FAILSAFE_CONCURRENT_PHASES =
      Set.of("after:test", "after:unit-test", "after:package");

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
        LOG.warn(
            "GlassBox: skipped for {} (glassbox.skip = true); its leak check does not run either.",
            project.getArtifactId());
        continue;
      }
      used = true;
      project.setContextValue(ACTIVE, Boolean.TRUE);
      if (concurrent) {
        project.setContextValue(CONCURRENT_SESSION, Boolean.TRUE);
      }
      addExecutionIfUnbound(plugin, "policy", "initialize");
      addExecutionIfUnbound(plugin, "fingerprint", "process-sources");
      if (concurrent) {
        rebound |= bindVerifyAfterPackage(session, project, plugin, verifyMustBeBound);
      }
      if (transformMustBeBound) {
        checkTransformBinding(project, plugin);
      }
      if (verifyMustBeBound) {
        checkVerifyBinding(session, project, plugin);
      }
      if (concurrent && requested.mayRunIntegrationTests()) {
        checkFailsafeBinding(project);
      }
      if (Settings.javacPlugin(session, project, plugin)) {
        JavacPluginInjector.inject(
            project, plugin.getVersion(), Settings.allowGlassBoxInMain(session, project, plugin));
      }
    }
    if (rebound) {
      LOG.info("GlassBox: Maven 4 concurrent builder: leak check bound to {}", AFTER_PACKAGE);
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

  /**
   * Fails the build if no {@code transform} execution of this plugin is bound to a real phase: none
   * declared, or every one set to phase {@code none}. Without it test compilation would fail with a
   * message about {@code transform} not having run in a build that never could run it, which reads
   * as if the goal had been invoked alone. An execution skipped by its own {@code skip} counts as
   * bound: {@link TransformMojo} then records the skip and tests run unopened, as the POM asked.
   */
  private void checkTransformBinding(MavenProject project, Plugin plugin)
      throws MavenExecutionException {
    String problem = transformBindingProblem(plugin);
    if (problem == null) {
      return;
    }
    throw new MavenExecutionException(
        "GlassBox: "
            + problem
            + " for "
            + project.getArtifactId()
            + ": test compilation and tests need the opened classes it builds. Bind glassbox:transform"
            + " (<execution><goals><goal>transform</goal></goals></execution>), or switch GlassBox off"
            + " with -Dglassbox.skip=true.",
        project.getFile());
  }

  /**
   * @return why no {@code transform} execution of this plugin is bound to a real phase, or {@code
   *     null} if at least one is
   */
  static String transformBindingProblem(Plugin plugin) {
    boolean found = false;
    for (PluginExecution execution : plugin.getExecutions()) {
      if (!execution.getGoals().contains("transform")) {
        continue;
      }
      found = true;
      if (!"none".equals(execution.getPhase())) {
        return null;
      }
    }
    return found
        ? "its transform goal is bound to phase none on every execution"
        : "its transform goal is not bound to any phase";
  }

  /**
   * Fails the build if no {@code verify} execution of this plugin would actually run: none bound,
   * or every bound one set to phase {@code none} or skipped on that execution alone (bypassing the
   * plugin-level {@code skip} the loop above already checked). {@code failOnLeak = false} turns
   * that failure into the same warning {@code glassbox:verify} itself logs when it runs.
   */
  private void checkVerifyBinding(MavenSession session, MavenProject project, Plugin plugin)
      throws MavenExecutionException {
    String problem = verifyBindingProblem(plugin);
    if (problem == null) {
      return;
    }
    String message =
        "GlassBox: "
            + problem
            + " for "
            + project.getArtifactId()
            + ": a leaking archive would pass unnoticed. Bind glassbox:verify "
            + (project.getContextValue(CONCURRENT_SESSION) == null
                ? "to phase verify"
                // The concurrent builder refuses an explicit phase verify (see
                // bindVerifyAfterPackage).
                : "without a phase (it then runs at " + AFTER_PACKAGE + " on this builder)")
            + ", not skipped (<execution><goals><goal>verify</goal></goals></execution>), or accept the"
            + " risk with -Dglassbox.failOnLeak=false (then every build logs ["
            + RuleId.GB0602
            + "]).";
    if (Settings.failOnLeakOff(session, project, plugin)) {
      LOG.warn(message);
      return;
    }
    throw new MavenExecutionException(message, project.getFile());
  }

  /**
   * Fails the build if Failsafe's {@code integration-test} or {@code verify} goal is bound to a
   * phase that Maven 4's concurrent builder orders before the compilation. In 4.0.0-rc-7 that
   * builder runs the default phases {@code integration-test} and {@code verify} right after {@code
   * validate}, before the tests are compiled: Failsafe then finds no test, or none of the opened
   * classes. It is a correctness issue, so {@code failOnLeak} does not soften it. Accepted are the
   * phases the builder orders after the tests ({@code after:test}, {@code after:unit-test}) or
   * after the packaging ({@code after:package}), and {@code none}.
   */
  private void checkFailsafeBinding(MavenProject project) throws MavenExecutionException {
    Plugin failsafe = project.getPlugin(FAILSAFE_KEY);
    if (failsafe == null) {
      return;
    }
    for (PluginExecution execution : failsafe.getExecutions()) {
      boolean failsafeGoal =
          execution.getGoals().contains("integration-test")
              || execution.getGoals().contains("verify");
      String phase = execution.getPhase();
      if (failsafeGoal && !"none".equals(phase) && !isAfterTests(phase)) {
        throw new MavenExecutionException(
            "GlassBox: under Maven 4's concurrent builder (-b concurrent) Failsafe's integration"
                + " tests run before compilation (Maven 4.0.0-rc-7 lifecycle), so they would find"
                + " no tests or none of the opened classes; the execution "
                + execution.getId()
                + " of "
                + project.getArtifactId()
                + " is bound to "
                + (phase == null || phase.isBlank() ? "its default phase" : "phase " + phase)
                + ". Bind failsafe:integration-test and failsafe:verify to after:test, for"
                + " example <execution><id>integration</id><phase>after:test</phase><goals>"
                + "<goal>integration-test</goal><goal>verify</goal></goals></execution>,"
                + " or build without -b concurrent.",
            project.getFile());
      }
    }
  }

  private static boolean isAfterTests(String phase) {
    return phase != null && FAILSAFE_CONCURRENT_PHASES.contains(phase);
  }

  /**
   * Under the concurrent builder, binds the {@code verify} goal of every execution without a phase
   * to {@link #AFTER_PACKAGE}: that builder runs {@code install} and {@code deploy} without the
   * phase {@code verify}, and the phase {@code verify} itself before any archive exists. A goal
   * that shares its execution with other goals moves to an execution of its own, so those keep
   * their default phases. An execution with a phase of its own that does not run after the archive
   * is built fails the build (or warns with {@code failOnLeak = false}, like a missing binding), if
   * the requested goals could build an archive at all.
   *
   * @return whether an execution was rebound
   */
  private boolean bindVerifyAfterPackage(
      MavenSession session, MavenProject project, Plugin plugin, boolean archiveMayBeBuilt)
      throws MavenExecutionException {
    boolean rebound = false;
    for (PluginExecution execution : new ArrayList<>(plugin.getExecutions())) {
      if (!execution.getGoals().contains("verify")) {
        continue;
      }
      String phase = execution.getPhase();
      if (phase == null || phase.isBlank()) {
        if (execution.getGoals().size() == 1) {
          execution.setPhase(AFTER_PACKAGE);
        } else {
          execution.removeGoal("verify");
          plugin.addExecution(verifyExecution(plugin, execution));
        }
        rebound = true;
      } else if (archiveMayBeBuilt && !"none".equals(phase) && !AFTER_PACKAGE.equals(phase)) {
        String message =
            "GlassBox: the glassbox:verify execution "
                + execution.getId()
                + " is bound to phase "
                + phase
                + " for "
                + project.getArtifactId()
                + ", which Maven 4's concurrent builder (-b concurrent) does not run after the"
                + " archive is built (install and deploy skip the phase verify), so a leaking"
                + " archive would pass unnoticed. Remove the phase or use "
                + AFTER_PACKAGE
                + ", or build without -b concurrent.";
        if (Settings.failOnLeakOff(session, project, plugin, execution)) {
          LOG.warn(message);
        } else {
          throw new MavenExecutionException(message, project.getFile());
        }
      }
    }
    return rebound;
  }

  /**
   * The {@code verify} goal of {@code source} as an execution of its own at {@link #AFTER_PACKAGE},
   * under an id no other execution of {@code plugin} has.
   */
  private static PluginExecution verifyExecution(Plugin plugin, PluginExecution source) {
    PluginExecution execution = new PluginExecution();
    // An execution of that id may already be in the POM: a clash, so count up to a free one.
    String id = source.getId() + "-verify";
    for (int counter = 2; plugin.getExecutionsAsMap().containsKey(id); counter++) {
      id = source.getId() + "-verify-" + counter;
    }
    execution.setId(id);
    execution.setPhase(AFTER_PACKAGE);
    execution.setGoals(new ArrayList<>(List.of("verify")));
    execution.setInherited(source.getInherited());
    if (source.getConfiguration() instanceof Xpp3Dom configuration) {
      execution.setConfiguration(new Xpp3Dom(configuration));
    }
    return execution;
  }

  /**
   * @return why no {@code verify} execution of this plugin would run, or {@code null} if at least
   *     one does
   */
  private static String verifyBindingProblem(Plugin plugin) {
    List<PluginExecution> executions = plugin.getExecutions();
    boolean found = false;
    for (PluginExecution execution : executions) {
      if (!execution.getGoals().contains("verify")) {
        continue;
      }
      found = true;
      // Maven has already interpolated <phase> and <skip> by the time this hook runs, command
      // line first, then the project's own properties, so <skip>${skipLeaks}</skip> counts too.
      if ("none".equals(execution.getPhase())) {
        continue;
      }
      if (Settings.skipConfigured(execution)) {
        continue;
      }
      return null;
    }
    return found
        ? "its verify goal is bound to phase none or skipped on every execution"
        : "its verify goal is not bound to any phase";
  }

  /**
   * Adds an execution of {@code goal} at {@code phase} to {@code plugin}'s model, unless one is
   * bound already (to any phase, including {@code none}): a POM that binds or disables the goal
   * itself is left alone. Mutating the model here, like {@link JavacPluginInjector} does for the
   * compiler plugin, is enough for Maven to run the goal; a build that reaches it only through a
   * direct goal invocation (for example {@code mvn glassbox:transform} alone) never evaluates this
   * binding. {@code fingerprint} is optional ({@link TransformMojo} keeps its own fallback); {@code
   * policy} is not, because the compiler reads the policy file it writes.
   *
   * <p>Carries over the plugin-level {@code <configuration>}, the way Maven's model builder already
   * merges it into every execution declared in the POM itself, before this hook ever runs: an
   * execution added here afterwards would otherwise read only its own, empty configuration.
   */
  private static void addExecutionIfUnbound(Plugin plugin, String goal, String phase) {
    for (PluginExecution execution : plugin.getExecutions()) {
      if (execution.getGoals().contains(goal)) {
        return;
      }
    }
    PluginExecution execution = new PluginExecution();
    execution.setId("glassbox-" + goal);
    execution.setPhase(phase);
    execution.setGoals(new ArrayList<>(List.of(goal)));
    if (plugin.getConfiguration() instanceof Xpp3Dom configuration) {
      execution.setConfiguration(new Xpp3Dom(configuration));
    }
    plugin.addExecution(execution);
  }
}
