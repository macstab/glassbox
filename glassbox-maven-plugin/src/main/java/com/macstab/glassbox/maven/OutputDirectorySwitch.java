/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.io.File;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.execution.ExecutionEvent;
import org.apache.maven.execution.ExecutionListener;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.slf4j.LoggerFactory;

/**
 * Points {@code project.build.outputDirectory} to the opened classes and the dependency artifacts
 * opened with {@code @GlassBoxFor} to their opened copies, for the duration of exactly the mojo
 * executions that compile or run tests, and restores them right after. Failsafe gets its {@code
 * classesDirectory} instead, because it otherwise runs against the packaged jar.
 *
 * <p>Maven configures a mojo after the {@code MojoStarted} event, so expressions such as {@code
 * ${project.testClasspathElements}} and {@code ${project.build.outputDirectory}} see the opened
 * classes. Every other mojo, every other project of the reactor and all packaging see the compiler
 * output, even if the build stops at any phase. State is kept per mojo execution, so parallel
 * builds ({@code -T}) are safe. Under Maven 4's concurrent builder other modules resolve this
 * project while its tests run; they get the project artifact's file, which {@code compile} sets
 * to the compiler output and this class never touches ({@code glassbox:transform} refuses a
 * concurrent build without that file).
 *
 * <p>After Surefire or Failsafe, the JaCoCo execution data of the run is translated to the original
 * classes ({@link CoverageTranslation}), so JaCoCo's report goals, its aggregation and every other
 * tool read the compiler output, never the opened classes. If a file cannot be translated, a
 * successful run fails with the reason; after failed tests, the reason is logged.
 */
final class OutputDirectorySwitch implements ExecutionListener {

  /** Mojos that see the opened classes: {@code groupId:artifactId:goal}. */
  static final Set<String> SWITCHED_GOALS =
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
      try {
        CoverageTranslation.afterTests(
            event.getSession(), event.getProject(), event.getMojoExecution());
      } catch (IllegalStateException e) {
        // The build fails for the tests already; their failure is the one to report.
        LoggerFactory.getLogger(OutputDirectorySwitch.class).warn(e.getMessage());
      }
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
      markTestScope(execution);
    }
    Switched switched = new Switched();
    Object opened = project.getContextValue(GlassBoxExtension.OPENED_CLASSES);
    if (opened instanceof String path && new File(path).isDirectory()) {
      switched.outputDirectory = project.getBuild().getOutputDirectory();
      project.getBuild().setOutputDirectory(path);
      if (execution.getArtifactId().equals("maven-failsafe-plugin")) {
        useOpenedClasses(execution, path, switched);
      }
    }
    if (project.getContextValue(GlassBoxExtension.REPLACED_ENTRIES) instanceof Map<?, ?> replaced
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
   * {@code classesDirectory} is set. Sets it to the opened classes for this execution only, unless
   * the POM sets it: the project artifact stays untouched, so no other module of the reactor can
   * resolve the opened classes through it.
   */
  private static void useOpenedClasses(MojoExecution execution, String opened, Switched switched) {
    Xpp3Dom configuration = execution.getConfiguration();
    if (configuration == null) {
      configuration = new Xpp3Dom("configuration");
      execution.setConfiguration(configuration);
    }
    Xpp3Dom classes = configuration.getChild("classesDirectory");
    if (classes == null) {
      classes = new Xpp3Dom("classesDirectory");
      configuration.addChild(classes);
    } else if (classes.getValue() != null && !classes.getValue().isBlank()) {
      return;
    }
    switched.classesDirectory = classes;
    switched.classesDirectoryValue = classes.getValue();
    classes.setValue(opened);
  }

  /** The GlassBox javac plugin argument of the test compilation says scope=test (GB0212). */
  private static void markTestScope(MojoExecution execution) {
    Xpp3Dom configuration = execution.getConfiguration();
    Xpp3Dom arguments =
        configuration == null ? null : configuration.getChild("compilerArgs");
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
    return SWITCHED_GOALS.contains(
        execution.getGroupId() + ":" + execution.getArtifactId() + ":" + execution.getGoal());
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
