/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.apache.maven.MavenExecutionException;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.macstab.glassbox.rules.RuleId;

/**
 * The checks and bindings {@link GlassBoxExtension} applies to the plugin declaration of a project
 * before the build starts: that {@code transform} and {@code verify} are bound to a real phase
 * where the requested goals need them, that Failsafe runs after the compilation under Maven 4's
 * concurrent builder, the rebinding of {@code verify} to {@code after:package} there, and the
 * automatic binding of {@code policy} and {@code fingerprint}.
 */
final class BindingGuard {

  private static final Logger LOG = LoggerFactory.getLogger(BindingGuard.class);

  /** Phase the concurrent builder runs the leak check in: after the archives are built. */
  static final String AFTER_PACKAGE = "after:package";

  /** Plugin key of Failsafe. */
  private static final String FAILSAFE_KEY = "org.apache.maven.plugins:maven-failsafe-plugin";

  /** Phases under which the concurrent builder runs Failsafe after the tests are compiled. */
  private static final Set<String> FAILSAFE_CONCURRENT_PHASES =
      Set.of("after:test", "after:unit-test");

  /** Name of the plugin in messages. */
  private static final String PLUGIN_ARTIFACT = "glassbox-maven-plugin";

  /**
   * The parameters of {@link AbstractGlassBoxMojo} that shape the policy file, the ones the
   * auto-added {@code policy} and {@code fingerprint} executions take from the POM's own execution.
   */
  static final List<String> POLICY_PARAMETERS =
      List.of(
          "allowGlassBoxInMain",
          "denyTargets",
          "denyMemberNames",
          "denyMemberTypes",
          "testPackages",
          "testClasses",
          "denyTestPackages",
          "denyTestClasses",
          "frameworkPackages",
          "severities",
          "allowAccept",
          "closeExpired",
          "requiredAttributes",
          "requiredAudit");

  private BindingGuard() {}

  /**
   * Fails the build if no {@code transform} execution of this plugin is bound to a real phase: none
   * declared, or every one set to phase {@code none}. Without it test compilation would fail with a
   * message about {@code transform} not having run in a build that never could run it, which reads
   * as if the goal had been invoked alone. An execution skipped by its own {@code skip} counts as
   * bound: {@link TransformMojo} then records the skip and tests run unopened, as the POM asked.
   */
  static void checkTransformBinding(MavenProject project, Plugin plugin)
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
  static void checkVerifyBinding(MavenSession session, MavenProject project, Plugin plugin)
      throws MavenExecutionException {
    String problem = verifyBindingProblem(session, project, plugin);
    if (problem == null) {
      return;
    }
    String message =
        "GlassBox: "
            + problem
            + " for "
            + project.getArtifactId()
            + ": a leaking archive would pass unnoticed. Bind glassbox:verify "
            + (project.getContextValue(ContextKeys.CONCURRENT_SESSION) == null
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
   * phases the builder orders after the tests ({@code after:test}, {@code after:unit-test}) and
   * {@code none}; an execution Failsafe skips ({@code skipITs}, {@code skipTests}, {@code skip},
   * {@code skipExec}) is not checked. Not {@code after:package}: there the builder runs Failsafe
   * after the jar, but the tests were never compiled, so it finds none.
   */
  static void checkFailsafeBinding(MavenSession session, MavenProject project)
      throws MavenExecutionException {
    Plugin failsafe = project.getPlugin(FAILSAFE_KEY);
    if (failsafe == null) {
      return;
    }
    for (PluginExecution execution : failsafe.getExecutions()) {
      boolean failsafeGoal =
          execution.getGoals().contains("integration-test")
              || execution.getGoals().contains("verify");
      String phase = execution.getPhase();
      if (failsafeGoal
          && !"none".equals(phase)
          && !isAfterTests(phase)
          && !failsafeSkipped(session, project, failsafe, execution)) {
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

  /**
   * Whether Failsafe does nothing for this execution, however it is skipped: {@code skip}, {@code
   * skipTests}, {@code skipExec} or {@code skipITs}, in the execution or the plugin configuration
   * or through their user properties, read the way Maven reads the mojo parameter.
   */
  private static boolean failsafeSkipped(
      MavenSession session, MavenProject project, Plugin failsafe, PluginExecution execution) {
    for (String[] flag :
        new String[][] {
          {"skip", "maven.test.skip"},
          {"skipTests", "skipTests"},
          {"skipExec", "maven.test.skip.exec"},
          {"skipITs", "skipITs"},
        }) {
      if (Settings.isTrue(
          Settings.resolve(
              session,
              project,
              flag[1],
              Settings.configValue(execution.getConfiguration(), flag[0]),
              Settings.configValue(failsafe.getConfiguration(), flag[0])))) {
        return true;
      }
    }
    return false;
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
  static boolean bindVerifyAfterPackage(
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
  private static String verifyBindingProblem(
      MavenSession session, MavenProject project, Plugin plugin) {
    List<PluginExecution> executions = plugin.getExecutions();
    boolean found = false;
    for (PluginExecution execution : executions) {
      if (!execution.getGoals().contains("verify")) {
        continue;
      }
      found = true;
      // Maven has already interpolated <phase> and <skip> by the time this hook runs, command
      // line first, then the project's own properties, so <skip>${skipLeaks}</skip> counts too;
      // an execution that leaves skip unset follows -Dglassbox.skip, as its goal does.
      if ("none".equals(execution.getPhase())) {
        continue;
      }
      if (Settings.skip(session, project, plugin, execution)) {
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
   * execution added here afterwards would otherwise read only its own, empty configuration. The
   * policy settings of the POM's own executions ({@link #POLICY_PARAMETERS}) carry over too, and
   * {@code skip} is {@code false}: the project is active, so some execution of the plugin runs, and
   * {@code -Dglassbox.skip} must not turn off the policy it needs.
   *
   * @throws MavenExecutionException if the POM's executions configure the policy differently, so
   *     that no single configuration applies to the policy file they share
   */
  static void addExecutionIfUnbound(MavenProject project, Plugin plugin, String goal, String phase)
      throws MavenExecutionException {
    for (PluginExecution execution : plugin.getExecutions()) {
      if (execution.getGoals().contains(goal)) {
        return;
      }
    }
    PluginExecution execution = new PluginExecution();
    execution.setId("glassbox-" + goal);
    execution.setPhase(phase);
    execution.setGoals(new ArrayList<>(List.of(goal)));
    Xpp3Dom configuration =
        plugin.getConfiguration() instanceof Xpp3Dom dom
            ? new Xpp3Dom(dom)
            : new Xpp3Dom("configuration");
    Xpp3Dom own = ownPolicyConfiguration(project, plugin);
    for (Xpp3Dom setting : own.getChildren()) {
      putChild(configuration, setting);
    }
    Xpp3Dom skip = new Xpp3Dom("skip");
    skip.setValue("false");
    putChild(configuration, skip);
    execution.setConfiguration(configuration);
    plugin.addExecution(execution);
  }

  /**
   * The policy settings the POM's executions of {@code plugin} set beyond the plugin level: those
   * of the one execution that deviates from it, or of several that agree.
   *
   * @throws MavenExecutionException if executions deviate in different ways
   */
  private static Xpp3Dom ownPolicyConfiguration(MavenProject project, Plugin plugin)
      throws MavenExecutionException {
    Xpp3Dom pluginLevel = policySettings(plugin.getConfiguration());
    Xpp3Dom own = pluginLevel;
    PluginExecution first = null;
    for (PluginExecution execution : plugin.getExecutions()) {
      Xpp3Dom settings = policySettings(execution.getConfiguration());
      if (sameSettings(settings, pluginLevel)) {
        continue;
      }
      if (first != null && !sameSettings(settings, own)) {
        throw new MavenExecutionException(
            "GlassBox: the executions "
                + first.getId()
                + " and "
                + execution.getId()
                + " of "
                + PLUGIN_ARTIFACT
                + " configure the policy of "
                + project.getArtifactId()
                + " differently, but all goals share one policy file. Set "
                + POLICY_PARAMETERS
                + " once, in the plugin-level <configuration>, or alike in every execution.",
            project.getFile());
      }
      first = execution;
      own = settings;
    }
    return own;
  }

  /**
   * Whether two settings say the same: equal names and values, and nested children that match one
   * to one in any order. {@link Xpp3Dom#equals} is order-sensitive, so the same {@code severities}
   * or the same pattern list written in another order would count as a conflict.
   */
  private static boolean sameSettings(Xpp3Dom first, Xpp3Dom second) {
    if (!first.getName().equals(second.getName())
        || !Objects.equals(first.getValue(), second.getValue())
        || first.getChildCount() != second.getChildCount()) {
      return false;
    }
    List<Xpp3Dom> unmatched = new ArrayList<>(List.of(second.getChildren()));
    for (Xpp3Dom child : first.getChildren()) {
      if (!removeSame(unmatched, child)) {
        return false;
      }
    }
    return true;
  }

  /** Removes the first of {@code candidates} that says the same as {@code child}, if any. */
  private static boolean removeSame(List<Xpp3Dom> candidates, Xpp3Dom child) {
    for (Iterator<Xpp3Dom> it = candidates.iterator(); it.hasNext(); ) {
      if (sameSettings(child, it.next())) {
        it.remove();
        return true;
      }
    }
    return false;
  }

  /** The children of {@code configuration} that are policy settings, in the order of the list. */
  private static Xpp3Dom policySettings(Object configuration) {
    Xpp3Dom settings = new Xpp3Dom("configuration");
    if (configuration instanceof Xpp3Dom dom) {
      for (String name : POLICY_PARAMETERS) {
        Xpp3Dom child = dom.getChild(name);
        if (child != null) {
          settings.addChild(new Xpp3Dom(child));
        }
      }
    }
    return settings;
  }

  /** Sets {@code child} in {@code configuration}, replacing a child of the same name. */
  private static void putChild(Xpp3Dom configuration, Xpp3Dom child) {
    for (int i = 0; i < configuration.getChildCount(); i++) {
      if (child.getName().equals(configuration.getChild(i).getName())) {
        configuration.removeChild(i);
        break;
      }
    }
    configuration.addChild(new Xpp3Dom(child));
  }
}
