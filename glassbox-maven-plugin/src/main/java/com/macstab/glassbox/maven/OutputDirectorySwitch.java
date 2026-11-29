/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.io.File;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import org.apache.maven.execution.ExecutionEvent;
import org.apache.maven.execution.ExecutionListener;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.project.MavenProject;

/**
 * Points {@code project.build.outputDirectory} to the opened classes for the duration of exactly
 * the mojo executions that compile or run tests, and restores it right after.
 *
 * <p>Maven configures a mojo after the {@code MojoStarted} event, so expressions such as {@code
 * ${project.testClasspathElements}} and {@code ${project.build.outputDirectory}} see the opened
 * classes. Every other mojo, every other project of the reactor and all packaging see the compiler
 * output, even if the build stops at any phase. State is kept per mojo execution, so parallel
 * builds ({@code -T}) are safe.
 */
final class OutputDirectorySwitch implements ExecutionListener {

  /** Mojos that see the opened classes: {@code groupId:artifactId:goal}. */
  static final Set<String> SWITCHED_GOALS =
      Set.of(
          "org.apache.maven.plugins:maven-compiler-plugin:testCompile",
          "org.apache.maven.plugins:maven-surefire-plugin:test",
          "org.apache.maven.plugins:maven-failsafe-plugin:integration-test",
          "org.jacoco:jacoco-maven-plugin:report",
          "org.jacoco:jacoco-maven-plugin:report-integration",
          "org.jacoco:jacoco-maven-plugin:check");

  private final ExecutionListener delegate;
  private final Map<MojoExecution, String> originals = new IdentityHashMap<>();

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
    restore(event);
  }

  @Override
  public void mojoFailed(ExecutionEvent event) {
    if (delegate != null) {
      delegate.mojoFailed(event);
    }
    restore(event);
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
    Object opened = project.getContextValue(GlassBoxExtension.OPENED_CLASSES);
    if (!(opened instanceof String path) || !new File(path).isDirectory()) {
      return;
    }
    synchronized (originals) {
      originals.put(execution, project.getBuild().getOutputDirectory());
    }
    project.getBuild().setOutputDirectory(path);
  }

  private void restore(ExecutionEvent event) {
    MojoExecution execution = event.getMojoExecution();
    if (execution == null) {
      return;
    }
    String original;
    synchronized (originals) {
      original = originals.remove(execution);
    }
    if (original != null) {
      event.getProject().getBuild().setOutputDirectory(original);
    }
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
