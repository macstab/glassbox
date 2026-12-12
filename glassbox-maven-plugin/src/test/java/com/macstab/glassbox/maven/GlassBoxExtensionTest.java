/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.apache.maven.MavenExecutionException;
import org.apache.maven.execution.DefaultMavenExecutionRequest;
import org.apache.maven.execution.DefaultMavenExecutionResult;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.Test;

class GlassBoxExtensionTest {

  @Test
  void booleansAreReadTheWayMavenReadsThem() {
    assertTrue(GlassBoxExtension.isTrue("true"));
    assertTrue(GlassBoxExtension.isTrue("TRUE"));
    assertTrue(GlassBoxExtension.isTrue("True"));
    assertFalse(GlassBoxExtension.isTrue("false"));
    assertFalse(GlassBoxExtension.isTrue("yes"));
    assertFalse(GlassBoxExtension.isTrue(null));
  }

  @Test
  void transformWithoutAnyExecutionIsNotBound() {
    Plugin plugin = plugin(execution("verify", null));

    assertEquals(
        "its transform goal is not bound to any phase",
        GlassBoxExtension.transformBindingProblem(plugin));
  }

  @Test
  void transformOnlyInPhaseNoneIsReported() {
    Plugin plugin = plugin(execution("transform", "none"), execution("verify", null));

    assertEquals(
        "its transform goal is bound to phase none on every execution",
        GlassBoxExtension.transformBindingProblem(plugin));
  }

  @Test
  void oneBoundTransformExecutionIsEnough() {
    assertNull(
        GlassBoxExtension.transformBindingProblem(
            plugin(execution("transform", "none"), execution("transform", null))));
    assertNull(
        GlassBoxExtension.transformBindingProblem(
            plugin(execution("transform", "process-classes"))));
  }

  @Test
  void aTestCompilingBuildWithoutTransformFailsWithTheBinding() {
    MavenProject project = project(plugin(execution("verify", null)));

    MavenExecutionException e =
        assertThrows(
            MavenExecutionException.class,
            () -> new GlassBoxExtension().afterProjectsRead(session(project, "verify")));

    assertTrue(
        e.getMessage().contains("its transform goal is not bound to any phase"), e.getMessage());
    assertFalse(e.getMessage().contains("did not run"), e.getMessage());
  }

  @Test
  void aBuildThatNeverCompilesTestsNeedsNoTransform() throws Exception {
    MavenProject project = project(plugin(execution("verify", null)));

    new GlassBoxExtension().afterProjectsRead(session(project, "compile"));
    new GlassBoxExtension().afterProjectsRead(session(project, "clean"));
  }

  @Test
  void aSkippedProjectIsLeftAloneWhateverCaseSkipIsWrittenIn() throws Exception {
    Plugin plugin = plugin(execution("verify", null));
    plugin.setConfiguration(configuration("skip", "TRUE"));
    MavenProject project = project(plugin);

    new GlassBoxExtension().afterProjectsRead(session(project, "verify"));

    assertNull(project.getContextValue(GlassBoxExtension.ACTIVE));
  }

  @Test
  void settingsComeFromSystemPropertiesToo() {
    Plugin plugin = plugin();
    MavenProject project = project(plugin);
    MavenSession session = session(project);
    session.getSystemProperties().setProperty("glassbox.skip", "true");

    assertEquals("true", GlassBoxExtension.setting(session, project, plugin, "skip"));
  }

  private static Plugin plugin(PluginExecution... executions) {
    Plugin plugin = new Plugin();
    plugin.setGroupId("com.macstab.glassbox");
    plugin.setArtifactId("glassbox-maven-plugin");
    plugin.setConfiguration(configuration("javacPlugin", "false"));
    for (PluginExecution execution : executions) {
      plugin.addExecution(execution);
    }
    return plugin;
  }

  private static PluginExecution execution(String goal, String phase) {
    PluginExecution execution = new PluginExecution();
    execution.setId(goal + "-" + phase);
    execution.setPhase(phase);
    execution.setGoals(List.of(goal));
    return execution;
  }

  private static Xpp3Dom configuration(String name, String value) {
    Xpp3Dom configuration = new Xpp3Dom("configuration");
    Xpp3Dom child = new Xpp3Dom(name);
    child.setValue(value);
    configuration.addChild(child);
    return configuration;
  }

  private static MavenProject project(Plugin plugin) {
    MavenProject project = new MavenProject();
    project.setArtifactId("shop");
    project.getBuild().addPlugin(plugin);
    return project;
  }

  @SuppressWarnings("deprecation")
  static MavenSession session(MavenProject project, String... goals) {
    DefaultMavenExecutionRequest request = new DefaultMavenExecutionRequest();
    request.setGoals(List.of(goals));
    return new MavenSession(null, request, new DefaultMavenExecutionResult(), project);
  }
}
