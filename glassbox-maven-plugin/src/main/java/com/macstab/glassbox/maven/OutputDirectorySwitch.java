/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.execution.ExecutionEvent;
import org.apache.maven.execution.ExecutionListener;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Points {@code project.build.outputDirectory} to the opened classes and the dependency artifacts
 * opened with {@code @GlassBoxFor} to their opened copies, for the duration of exactly the mojo
 * executions that compile or run tests, and restores them right after. Every goal that runs tests
 * (Surefire and Failsafe) also gets its {@code classesDirectory} set, because Failsafe otherwise
 * runs against the packaged jar.
 *
 * <p>Maven configures a mojo after the {@code MojoStarted} event, so expressions such as {@code
 * ${project.testClasspathElements}} and {@code ${project.build.outputDirectory}} see the opened
 * classes. Every other mojo, every other project of the reactor and all packaging see the compiler
 * output, even if the build stops at any phase. State is kept per mojo execution, so parallel
 * builds ({@code -T}) are safe. Under Maven 4's concurrent builder other modules resolve this
 * project while its tests run; they get the project artifact's file, which {@code compile} sets to
 * the compiler output and this class never touches ({@code glassbox:transform} refuses a concurrent
 * build without that file). Running a compile or test goal alone, so that {@code
 * glassbox:transform} never ran in this process, fails that goal with a clear message instead of
 * silently testing the unopened classes.
 *
 * <p>After Surefire or Failsafe, the JaCoCo execution data of the run is translated to the original
 * classes ({@link CoverageTranslation}), so JaCoCo's report goals, its aggregation and every other
 * tool read the compiler output, never the opened classes. If a file cannot be translated, the
 * reason is logged as a warning and recorded in the project, where {@code glassbox:verify} of that
 * project reports it as a failure.
 *
 * <p>When test compilation starts, the compiler output is as the main artifact will hold it: if a
 * plugin changed it after {@code glassbox:transform} copied it, the copy is made again ({@link
 * TransformMojo.Refresh}). The test source roots are final then too: the policy's {@code
 * testSourceRoots} is brought up to date then ({@link PolicyTestRoots}).
 *
 * <p>The failures raised from here are the missing {@code glassbox:transform}, a configuration
 * error that must stop before any test runs, and a renewed copy that cannot be made. A listener can
 * only throw an internal error, which stops the whole reactor whatever {@code --fail-at-end} or
 * {@code --fail-never} say, and fires no project failure event.
 */
final class OutputDirectorySwitch implements ExecutionListener {

  private static final Logger LOG = LoggerFactory.getLogger(OutputDirectorySwitch.class);

  /**
   * Mojos that see the opened classes: {@code groupId:artifactId:goal}. They also fail outright
   * without the opened classes, so running one alone must say why. JaCoCo's report and check goals
   * are not here: they can run on their own, long after the tests, to regenerate a report from the
   * recorded execution data without recompiling or retesting anything; without the opened classes
   * they only report a coverage mismatch for the affected classes (see release-safety.md), not a
   * crash.
   */
  private static final Set<String> SWITCHED_GOALS =
      Set.of(
          "org.apache.maven.plugins:maven-compiler-plugin:testCompile",
          "org.apache.maven.plugins:maven-surefire-plugin:test",
          "org.apache.maven.plugins:maven-failsafe-plugin:integration-test");

  private final ExecutionListener delegate;
  private final Map<MojoExecution, Switched> originals = new IdentityHashMap<>();

  OutputDirectorySwitch(ExecutionListener delegate) {
    this.delegate = delegate;
  }

  @Override
  public void mojoStarted(ExecutionEvent event) {
    switchToOpened(event);
    if (delegate != null) {
      delegate.mojoStarted(event);
    }
  }

  @Override
  public void mojoSucceeded(ExecutionEvent event) {
    if (delegate != null) {
      delegate.mojoSucceeded(event);
    }
    if (restore(event) && runsTests(event.getMojoExecution())) {
      CoverageTranslation.afterTests(
          event.getSession(), event.getProject(), event.getMojoExecution());
    }
  }

  @Override
  public void mojoFailed(ExecutionEvent event) {
    if (delegate != null) {
      delegate.mojoFailed(event);
    }
    if (restore(event) && runsTests(event.getMojoExecution())) {
      CoverageTranslation.afterTests(
          event.getSession(), event.getProject(), event.getMojoExecution());
    }
  }

  @Override
  public void mojoSkipped(ExecutionEvent event) {
    if (delegate != null) {
      delegate.mojoSkipped(event);
    }
    restore(event);
  }

  private void switchToOpened(ExecutionEvent event) {
    MavenProject project = event.getProject();
    MojoExecution execution = event.getMojoExecution();
    if (project == null || execution == null || !isSwitched(execution)) {
      return;
    }
    if (execution.getGoal().equals("testCompile")) {
      requireCompilerThree(event.getSession(), project, execution);
      markTestScope(execution);
      refreshOpenedClasses(project);
      refreshTestRoots(project);
    }
    Switched switched = new Switched();
    Object opened = project.getContextValue(ContextKeys.OPENED_CLASSES);
    if (opened instanceof String path && new File(path).isDirectory()) {
      switched.outputDirectory = project.getBuild().getOutputDirectory();
      project.getBuild().setOutputDirectory(path);
      if (runsTests(execution)) {
        useOpenedClasses(execution, project, path, switched);
      }
    } else {
      requireTransformed(event, execution);
    }
    if (project.getContextValue(ContextKeys.REPLACED_ENTRIES) instanceof Map<?, ?> replaced
        && !replaced.isEmpty()) {
      for (Artifact artifact : project.getArtifacts()) {
        File file = artifact.getFile();
        Object copy = file == null ? null : replaced.get(file.getAbsolutePath());
        if (copy instanceof String path) {
          switched.artifacts.put(artifact, file);
          artifact.setFile(new File(path));
        }
      }
    }
    synchronized (originals) {
      originals.put(execution, switched);
    }
  }

  /**
   * Fails test compilation by maven-compiler-plugin 4.x of a project with opened
   * {@code @GlassBoxFor} copies. The copies reach a compilation through the files of {@code
   * project.getArtifacts()}, which version 3.x reads; 4.x resolves its test classpath itself,
   * through Maven 4's dependency resolver and the repository and reactor, and compiles against the
   * original libraries: every access to an opened member would then be reported as private. Better
   * a clear message here, before anything is switched, than that. A test compilation that is
   * skipped ({@code maven.test.skip}) compiles nothing and needs no copies. Like {@link
   * #requireTransformed}, it can only raise an internal error.
   */
  private static void requireCompilerThree(
      MavenSession session, MavenProject project, MojoExecution execution) {
    if (GlassBoxExtension.isMaven4(execution.getVersion())
        && !isTestExecutionSkipped(session, project, execution)
        && project.getContextValue(ContextKeys.REPLACED_ENTRIES) instanceof Map<?, ?> replaced
        && !replaced.isEmpty()) {
      throw new IllegalStateException(
          "GlassBox: maven-compiler-plugin "
              + execution.getVersion()
              + " compiles the tests of "
              + project.getArtifactId()
              + " against the original libraries, not against the opened copies of the "
              + "@GlassBoxFor libraries, so access to their opened members would still be an error."
              + " Use maven-compiler-plugin 3.x (3.16.0 is tested) for this project; it also works"
              + " on Maven 4.");
    }
  }

  /**
   * Opens the compiler output again if a plugin changed it after {@code glassbox:transform} copied
   * it ({@link TransformMojo.Refresh}), before the opened classes are shown to test compilation. A
   * failure to do so stops the build, as a missing transform does: the tests must not run against a
   * copy that no longer matches the classes.
   */
  private static void refreshOpenedClasses(MavenProject project) {
    if (project.getContextValue(ContextKeys.REFRESH) instanceof TransformMojo.Refresh refresh) {
      try {
        refresh.ifChanged();
      } catch (MojoExecutionException | MojoFailureException e) {
        throw new IllegalStateException(e.getMessage(), e);
      }
    }
  }

  /**
   * Writes the test source roots, final now, into the policy ({@link PolicyTestRoots}). A file that
   * cannot be read or written is logged, not thrown: a listener can only raise an internal error,
   * and the build itself does not need the roots, only the IDEs do.
   */
  private static void refreshTestRoots(MavenProject project) {
    if (!Boolean.TRUE.equals(project.getContextValue(ContextKeys.ACTIVE))) {
      return;
    }
    try {
      if (PolicyTestRoots.refresh(project)) {
        LOG.debug(
            "GlassBox: policy.json names the test source roots of {}", project.getArtifactId());
      }
    } catch (IOException | RuntimeException e) {
      LOG.warn(
          "GlassBox: cannot write the test source roots of {} to policy.json, so the IDEs may take"
              + " tests in a root added after glassbox:policy ran for main code: {}",
          project.getArtifactId(),
          e.toString());
    }
  }

  /**
   * {@code glassbox:transform} runs at {@code process-classes}, in the same {@code mvn} process as
   * a switched goal; a lifecycle build ({@code mvn test}, {@code mvn verify}, ...) always reaches
   * it first. Running the goal alone, in its own process, skips transform: without this check the
   * tests would run against the unopened classes and fail with a misleading {@code
   * IllegalAccessError} instead of a clear GlassBox message. If {@code glassbox:transform} itself
   * ran but skipped (its own {@code skip}, possibly only on that execution or behind an
   * expression), {@link ContextKeys#TRANSFORM_SKIPPED} is set and this check stays silent: the
   * tests then simply run unopened, exactly as without GlassBox.
   */
  private static void requireTransformed(ExecutionEvent event, MojoExecution execution) {
    MavenProject project = event.getProject();
    if (!Boolean.TRUE.equals(project.getContextValue(ContextKeys.ACTIVE))
        || Boolean.TRUE.equals(project.getContextValue(ContextKeys.TRANSFORM_SKIPPED))
        || isTestExecutionSkipped(event.getSession(), project, execution)) {
      return;
    }
    throw new IllegalStateException(
        "GlassBox: the opened classes are needed for "
            + execution.getArtifactId()
            + ":"
            + execution.getGoal()
            + ", but glassbox:transform did not run in this build; running it alone skips"
            + " transform. Run `mvn test` or `mvn verify` instead.");
  }

  /**
   * Whether the goal itself would do nothing, the way its own plugin decides it (surefire and
   * failsafe: {@code skip}, {@code skipTests}, {@code skipExec}; failsafe also {@code skipITs}; the
   * compiler plugin's {@code testCompile}: {@code skip} only). Each parameter is read the way Maven
   * reads it for the mojo ({@link Settings#resolve}): a value the POM sets wins, and only an unset
   * parameter follows its user property.
   */
  static boolean isTestExecutionSkipped(
      MavenSession session, MavenProject project, MojoExecution execution) {
    if (flag(session, project, execution, "skip", "maven.test.skip")) {
      return true;
    }
    if (execution.getGoal().equals("testCompile")) {
      return false;
    }
    if (flag(session, project, execution, "skipTests", "skipTests")
        || flag(session, project, execution, "skipExec", "maven.test.skip.exec")) {
      return true;
    }
    return execution.getGoal().equals("integration-test")
        && flag(session, project, execution, "skipITs", "skipITs");
  }

  private static boolean flag(
      MavenSession session,
      MavenProject project,
      MojoExecution execution,
      String parameter,
      String property) {
    Xpp3Dom configuration = execution.getConfiguration();
    Xpp3Dom child = configuration == null ? null : configuration.getChild(parameter);
    return Settings.isTrue(
        Settings.resolve(session, project, property, child == null ? null : child.getValue()));
  }

  private static String goalKey(MojoExecution execution) {
    return execution.getGroupId() + ":" + execution.getArtifactId() + ":" + execution.getGoal();
  }

  /** Restores what {@link #switchToOpened} changed; tells whether it changed anything. */
  private boolean restore(ExecutionEvent event) {
    MojoExecution execution = event.getMojoExecution();
    if (execution == null) {
      return false;
    }
    Switched switched;
    synchronized (originals) {
      switched = originals.remove(execution);
    }
    if (switched == null) {
      return false;
    }
    if (switched.outputDirectory != null) {
      event.getProject().getBuild().setOutputDirectory(switched.outputDirectory);
    }
    if (switched.classesDirectory != null) {
      switched.classesDirectory.setValue(switched.classesDirectoryValue);
    }
    switched.artifacts.forEach(Artifact::setFile);
    return true;
  }

  /** Surefire and Failsafe; their JaCoCo data is translated to the original classes. */
  private static boolean runsTests(MojoExecution execution) {
    return !execution.getGoal().equals("testCompile");
  }

  /**
   * Failsafe runs against the packaged jar, not {@code project.build.outputDirectory}, unless its
   * {@code classesDirectory} is set. Sets it, for every test-running goal (Surefire as well), to
   * the opened classes for this execution only, unless the POM sets a directory of its own: the
   * project artifact stays untouched, so no other module of the reactor can resolve the opened
   * classes through it. A value that is blank, still contains an unresolved {@code ${...}}
   * expression, or is the original output directory is no choice of its own
   * (spring-boot-starter-parent sets {@code ${project.build.outputDirectory}}, which Maven has
   * expanded by now) and is replaced too.
   */
  private static void useOpenedClasses(
      MojoExecution execution, MavenProject project, String opened, Switched switched) {
    Xpp3Dom configuration = execution.getConfiguration();
    if (configuration == null) {
      configuration = new Xpp3Dom("configuration");
      execution.setConfiguration(configuration);
    }
    Xpp3Dom classes = configuration.getChild("classesDirectory");
    if (classes == null) {
      classes = new Xpp3Dom("classesDirectory");
      configuration.addChild(classes);
    } else if (isOwnChoice(classes.getValue(), project, switched.outputDirectory)) {
      return;
    }
    switched.classesDirectory = classes;
    switched.classesDirectoryValue = classes.getValue();
    classes.setValue(opened);
  }

  /**
   * Whether a configured {@code classesDirectory} names something other than the original classes.
   */
  private static boolean isOwnChoice(String value, MavenProject project, String original) {
    if (value == null || value.isBlank() || value.contains("${")) {
      return false;
    }
    File basedir = project.getBasedir();
    Path configured = absolute(value.trim(), basedir);
    return !configured.equals(absolute(original, basedir));
  }

  private static Path absolute(String path, File basedir) {
    Path result = Path.of(path);
    if (!result.isAbsolute() && basedir != null) {
      result = basedir.toPath().resolve(result);
    }
    return result.toAbsolutePath().normalize();
  }

  /** The GlassBox javac plugin argument of the test compilation says scope=test (GB0212). */
  private static void markTestScope(MojoExecution execution) {
    Xpp3Dom configuration = execution.getConfiguration();
    Xpp3Dom arguments = configuration == null ? null : configuration.getChild("compilerArgs");
    if (arguments == null) {
      return;
    }
    for (Xpp3Dom argument : arguments.getChildren()) {
      String value = argument.getValue();
      if (value != null && value.startsWith("-Xplugin:GlassBox") && value.endsWith(" scope=main")) {
        argument.setValue(value.substring(0, value.length() - "main".length()) + "test");
      }
    }
  }

  /** What one mojo execution sees instead of the originals. */
  private static final class Switched {
    private String outputDirectory;
    private Xpp3Dom classesDirectory;
    private String classesDirectoryValue;
    private final Map<Artifact, File> artifacts = new IdentityHashMap<>();
  }

  private static boolean isSwitched(MojoExecution execution) {
    return SWITCHED_GOALS.contains(goalKey(execution));
  }

  @Override
  public void projectDiscoveryStarted(ExecutionEvent event) {
    if (delegate != null) {
      delegate.projectDiscoveryStarted(event);
    }
  }

  @Override
  public void sessionStarted(ExecutionEvent event) {
    if (delegate != null) {
      delegate.sessionStarted(event);
    }
  }

  @Override
  public void sessionEnded(ExecutionEvent event) {
    if (delegate != null) {
      delegate.sessionEnded(event);
    }
  }

  @Override
  public void projectSkipped(ExecutionEvent event) {
    if (delegate != null) {
      delegate.projectSkipped(event);
    }
  }

  @Override
  public void projectStarted(ExecutionEvent event) {
    if (delegate != null) {
      delegate.projectStarted(event);
    }
  }

  @Override
  public void projectSucceeded(ExecutionEvent event) {
    if (delegate != null) {
      delegate.projectSucceeded(event);
    }
  }

  @Override
  public void projectFailed(ExecutionEvent event) {
    if (delegate != null) {
      delegate.projectFailed(event);
    }
  }

  @Override
  public void forkStarted(ExecutionEvent event) {
    if (delegate != null) {
      delegate.forkStarted(event);
    }
  }

  @Override
  public void forkSucceeded(ExecutionEvent event) {
    if (delegate != null) {
      delegate.forkSucceeded(event);
    }
  }

  @Override
  public void forkFailed(ExecutionEvent event) {
    if (delegate != null) {
      delegate.forkFailed(event);
    }
  }

  @Override
  public void forkedProjectStarted(ExecutionEvent event) {
    if (delegate != null) {
      delegate.forkedProjectStarted(event);
    }
  }

  @Override
  public void forkedProjectSucceeded(ExecutionEvent event) {
    if (delegate != null) {
      delegate.forkedProjectSucceeded(event);
    }
  }

  @Override
  public void forkedProjectFailed(ExecutionEvent event) {
    if (delegate != null) {
      delegate.forkedProjectFailed(event);
    }
  }
}
