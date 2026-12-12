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
 *   <li>It binds {@code glassbox:fingerprint} to {@code process-sources} for every project that
 *       does not already bind it itself, so the before-compile snapshot {@link FingerprintMojo}
 *       describes is not missed just because a POM forgot to list the goal.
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

  private static final Logger LOGGER = LoggerFactory.getLogger(GlassBoxExtension.class);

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

  /**
   * Default-lifecycle phases at or after {@code package}, where an archive could first be produced;
   * everything before it ({@code validate} .. {@code test}) never produces one. A direct plugin
   * goal (for example {@code jar:jar}) is deliberately not treated the same way: matching that
   * would need a maintained list of every packaging plugin's goals, for a path real builds rarely
   * take alone, while these phases cover the way projects normally build, release and deploy.
   * Naming one of them does not mean {@code verify} runs: {@code package} and {@code
   * integration-test} stop before it.
   */
  private static final Set<String> PACKAGE_OR_LATER_PHASES =
      Set.of(
          "package",
          "pre-integration-test",
          "integration-test",
          "post-integration-test",
          "verify",
          "install",
          "deploy");

  /**
   * Default-lifecycle phases at or after {@code test-compile}, the first one that needs the opened
   * classes {@code glassbox:transform} builds at {@code process-classes}.
   */
  private static final Set<String> TEST_COMPILE_OR_LATER_PHASES =
      Set.of(
          "test-compile",
          "process-test-classes",
          "test",
          "prepare-package",
          "package",
          "pre-integration-test",
          "integration-test",
          "post-integration-test",
          "verify",
          "install",
          "deploy");

  /** Phase the concurrent builder runs the leak check in: after the archives are built. */
  static final String AFTER_PACKAGE = "after:package";

  /** Id of Maven 4's concurrent builder ({@code -b concurrent}). */
  private static final String CONCURRENT_BUILDER = "concurrent";

  private final RuntimeInformation runtime;

  /** Creates the extension without knowing the Maven version; it then acts as on Maven 3. */
  public GlassBoxExtension() {
    this(null);
  }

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
    boolean verifyMustBeBound = requestsAnyPhase(session, PACKAGE_OR_LATER_PHASES);
    boolean transformMustBeBound = requestsAnyPhase(session, TEST_COMPILE_OR_LATER_PHASES);
    boolean concurrent = isMaven4ConcurrentBuild(session);
    boolean rebound = false;
    for (MavenProject project : session.getProjects()) {
      Plugin plugin = project.getPlugin(PLUGIN_KEY);
      if (plugin == null) {
        continue;
      }
      if (isTrue(setting(session, project, plugin, "skip"))) {
        LOGGER.warn(
            "GlassBox: skipped for {} (glassbox.skip = true); its leak check does not run either.",
            project.getArtifactId());
        continue;
      }
      used = true;
      project.setContextValue(ACTIVE, Boolean.TRUE);
      if (concurrent) {
        project.setContextValue(CONCURRENT_SESSION, Boolean.TRUE);
      }
      addFingerprintExecution(plugin);
      if (concurrent) {
        rebound |= bindVerifyAfterPackage(session, project, plugin, verifyMustBeBound);
      }
      if (transformMustBeBound) {
        checkTransformBinding(project, plugin);
      }
      if (verifyMustBeBound) {
        checkVerifyBinding(session, project, plugin);
      }
      if (!"false".equalsIgnoreCase(setting(session, project, plugin, "javacPlugin"))) {
        boolean allowMain =
            isTrue(setting(session, project, plugin, "allowGlassBoxInMain"))
                || Boolean.parseBoolean(
                    String.valueOf(System.getenv("GLASSBOX_ALLOW_GLASSBOX_IN_MAIN")).trim());
        JavacPluginInjector.inject(project, plugin.getVersion(), allowMain);
      }
    }
    if (rebound) {
      LOGGER.info("GlassBox: Maven 4 concurrent builder: leak check bound to {}", AFTER_PACKAGE);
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
    return runtime != null
        && isMaven4(runtime.getMavenVersion())
        && CONCURRENT_BUILDER.equals(session.getRequest().getBuilderId());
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
   * @return whether the requested goals name one of {@code phases}
   */
  private static boolean requestsAnyPhase(MavenSession session, Set<String> phases) {
    List<String> goals = session.getGoals();
    if (goals.isEmpty()) {
      // Maven applies the top-level project's defaultGoal itself once this hook returns; nothing
      // in session.getGoals() reflects that yet, so a plain `mvn` would otherwise go unchecked.
      String defaultGoal = session.getTopLevelProject().getDefaultGoal();
      goals = defaultGoal == null ? List.of() : List.of(defaultGoal.trim().split("\\s+"));
    }
    for (String goal : goals) {
      String phase = goal;
      if (phase.startsWith("before:") || phase.startsWith("after:")) {
        // Maven 4's phase selectors (`mvn before:package`, `mvn after:deploy`); the phase they
        // name, not the selector, is what matters.
        phase = phase.substring(phase.indexOf(':') + 1);
      }
      if (phases.contains(phase)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Maven's own reading of a boolean parameter: {@code true} in any case, anything else (including
   * {@code null}) is {@code false}.
   */
  static boolean isTrue(String value) {
    return Boolean.parseBoolean(value);
  }

  /**
   * A setting of the plugin as its mojos see it: {@code -Dglassbox.<name>} on the command line, the
   * project property {@code glassbox.<name>}, or {@code <name>} in the plugin's configuration, in
   * this order of precedence.
   *
   * @return the value, or {@code null} if it is not set
   */
  static String setting(MavenSession session, MavenProject project, Plugin plugin, String name) {
    String property = "glassbox." + name;
    for (String value :
        new String[] {
          session.getUserProperties().getProperty(property),
          session.getSystemProperties().getProperty(property),
          project.getProperties().getProperty(property),
          configValue(plugin, name),
        }) {
      if (value != null && !value.isBlank()) {
        return value.trim();
      }
    }
    return null;
  }

  /**
   * Whether {@code failOnLeak} is {@code false} for the {@code verify} goal as a whole: for every
   * execution of it, or, if none is declared, at plugin level.
   */
  static boolean failOnLeakOff(MavenSession session, MavenProject project, Plugin plugin) {
    List<PluginExecution> verifies =
        plugin.getExecutions().stream().filter(e -> e.getGoals().contains("verify")).toList();
    if (verifies.isEmpty()) {
      return failOnLeakOff(session, project, plugin, null);
    }
    return verifies.stream().allMatch(e -> failOnLeakOff(session, project, plugin, e));
  }

  /**
   * Whether {@code failOnLeak} is {@code false} for one {@code verify} execution, the way Maven
   * hands it to the mojo's {@code failOnLeak} parameter: the execution's own {@code
   * <configuration>} wins (Maven's model builder has already merged the plugin-level one into it,
   * and interpolated it), then the plugin-level one; only a parameter the POM leaves unset reads
   * {@code -Dglassbox.failOnLeak} (command line, then system properties) and the project property
   * of the same name. Unlike {@link #setting}, a value in the POM is not overridden by {@code -D},
   * exactly as it is not for the mojo itself.
   *
   * @param execution the {@code verify} execution, or {@code null} to read the plugin level only
   */
  static boolean failOnLeakOff(
      MavenSession session, MavenProject project, Plugin plugin, PluginExecution execution) {
    String property = "glassbox.failOnLeak";
    for (String value :
        new String[] {
          execution == null ? null : configValue(execution.getConfiguration(), "failOnLeak"),
          configValue(plugin, "failOnLeak"),
          session.getUserProperties().getProperty(property),
          session.getSystemProperties().getProperty(property),
          project.getProperties().getProperty(property),
        }) {
      if (value != null && !value.isBlank()) {
        return "false".equalsIgnoreCase(value.trim());
      }
    }
    return false;
  }

  static String configValue(Plugin plugin, String name) {
    return configValue(plugin.getConfiguration(), name);
  }

  private static String configValue(Object configuration, String name) {
    if (configuration instanceof Xpp3Dom dom) {
      Xpp3Dom child = dom.getChild(name);
      return child == null ? null : child.getValue();
    }
    return null;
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
            + ": a leaking archive would pass unnoticed. Bind glassbox:verify to phase verify, not"
            + " skipped (<execution><goals><goal>verify</goal></goals></execution>), or accept the"
            + " risk with -Dglassbox.failOnLeak=false (then every build logs ["
            + RuleId.GB0602
            + "]).";
    if (failOnLeakOff(session, project, plugin)) {
      LOGGER.warn(message);
      return;
    }
    throw new MavenExecutionException(message, project.getFile());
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
        if (failOnLeakOff(session, project, plugin, execution)) {
          LOGGER.warn(message);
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
      if (isTrue(configValue(execution.getConfiguration(), "skip"))) {
        continue;
      }
      return null;
    }
    return found
        ? "its verify goal is bound to phase none or skipped on every execution"
        : "its verify goal is not bound to any phase";
  }

  /**
   * Adds a {@code fingerprint} execution at {@code process-sources} to {@code plugin}'s model,
   * unless one is bound already (to any phase, including {@code none}): a POM that binds or
   * disables {@code fingerprint} itself is left alone. Mutating the model here, like {@link
   * JavacPluginInjector} does for the compiler plugin, is enough for Maven to run the goal; a build
   * that reaches it only through a direct goal invocation (for example {@code mvn
   * glassbox:transform} alone) never evaluates this binding, so {@link TransformMojo} keeps its own
   * fallback for that case.
   *
   * <p>Carries over the plugin-level {@code <configuration>}, the way Maven's model builder already
   * merges it into every execution declared in the POM itself, before this hook ever runs: an
   * execution added here afterwards would otherwise read only its own, empty configuration.
   */
  private static void addFingerprintExecution(Plugin plugin) {
    for (PluginExecution execution : plugin.getExecutions()) {
      if (execution.getGoals().contains("fingerprint")) {
        return;
      }
    }
    PluginExecution execution = new PluginExecution();
    execution.setId("glassbox-fingerprint");
    execution.setPhase("process-sources");
    execution.setGoals(new ArrayList<>(List.of("fingerprint")));
    if (plugin.getConfiguration() instanceof Xpp3Dom configuration) {
      execution.setConfiguration(new Xpp3Dom(configuration));
    }
    plugin.addExecution(execution);
  }
}
