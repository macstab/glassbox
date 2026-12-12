/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.Test;

class OutputDirectorySwitchTest {

  private final MavenProject project = new MavenProject();
  private final MavenSession session = GlassBoxExtensionTest.session(project);

  @Test
  void aSystemPropertySkipsLikeTheCommandLine() {
    session.getSystemProperties().setProperty("skipTests", "true");

    assertTrue(OutputDirectorySwitch.isTestExecutionSkipped(session, project, surefire()));
  }

  @Test
  void theCommandLineBeatsASystemProperty() {
    session.getUserProperties().setProperty("skipTests", "false");
    session.getSystemProperties().setProperty("skipTests", "true");

    assertFalse(OutputDirectorySwitch.isTestExecutionSkipped(session, project, surefire()));
  }

  @Test
  void theProjectPropertiesComeLast() {
    project.getProperties().setProperty("skipTests", "true");
    assertTrue(OutputDirectorySwitch.isTestExecutionSkipped(session, project, surefire()));

    session.getSystemProperties().setProperty("skipTests", "false");
    assertFalse(OutputDirectorySwitch.isTestExecutionSkipped(session, project, surefire()));
  }

  @Test
  void trueIsReadInAnyCase() {
    session.getUserProperties().setProperty("skipTests", "TRUE");

    assertTrue(OutputDirectorySwitch.isTestExecutionSkipped(session, project, surefire()));
  }

  @Test
  void nothingSetSkipsNothing() {
    assertFalse(OutputDirectorySwitch.isTestExecutionSkipped(session, project, surefire()));
  }

  @Test
  void aValueTheTestPluginsPomSetsBeatsTheCommandLine() {
    session.getUserProperties().setProperty("skipTests", "true");
    session.getUserProperties().setProperty("maven.test.skip", "true");
    MojoExecution execution = surefire();
    set(execution, "skipTests", "false");
    set(execution, "skip", "false");

    // Surefire runs the tests here, so GlassBox must insist on the opened classes.
    assertFalse(OutputDirectorySwitch.isTestExecutionSkipped(session, project, execution));
  }

  @Test
  void aLiteralTrueInThePomSkips() {
    MojoExecution execution = surefire();
    set(execution, "skip", "true");

    assertTrue(OutputDirectorySwitch.isTestExecutionSkipped(session, project, execution));
  }

  @Test
  void theExpressionThePluginDescriptorLeavesInAnUnsetParameterFollowsTheProperty() {
    MojoExecution execution = surefire();
    set(execution, "skipTests", "${skipTests}");
    session.getUserProperties().setProperty("skipTests", "true");

    assertTrue(OutputDirectorySwitch.isTestExecutionSkipped(session, project, execution));
  }

  @Test
  void onlyFailsafeHonoursSkipITs() {
    session.getUserProperties().setProperty("skipITs", "true");

    assertTrue(OutputDirectorySwitch.isTestExecutionSkipped(session, project, failsafe()));
    assertFalse(OutputDirectorySwitch.isTestExecutionSkipped(session, project, surefire()));
  }

  @Test
  void testCompileOnlyHonoursMavenTestSkip() {
    session.getUserProperties().setProperty("skipTests", "true");
    MojoExecution testCompile = testCompile();
    assertFalse(OutputDirectorySwitch.isTestExecutionSkipped(session, project, testCompile));

    session.getUserProperties().setProperty("maven.test.skip", "true");
    assertTrue(OutputDirectorySwitch.isTestExecutionSkipped(session, project, testCompile));
  }

  @Test
  void skipExecFollowsItsOwnProperty() {
    session.getUserProperties().setProperty("maven.test.skip.exec", "true");

    assertTrue(OutputDirectorySwitch.isTestExecutionSkipped(session, project, surefire()));
  }

  static MojoExecution surefire() {
    return execution("maven-surefire-plugin", "test");
  }

  static MojoExecution failsafe() {
    return execution("maven-failsafe-plugin", "integration-test");
  }

  static MojoExecution testCompile() {
    return execution("maven-compiler-plugin", "testCompile");
  }

  private static MojoExecution execution(String artifactId, String goal) {
    MojoExecution execution =
        new MojoExecution(new org.apache.maven.plugin.descriptor.MojoDescriptor());
    execution.getMojoDescriptor().setGoal(goal);
    execution.setConfiguration(new Xpp3Dom("configuration"));
    org.apache.maven.plugin.descriptor.PluginDescriptor plugin =
        new org.apache.maven.plugin.descriptor.PluginDescriptor();
    plugin.setGroupId("org.apache.maven.plugins");
    plugin.setArtifactId(artifactId);
    execution.getMojoDescriptor().setPluginDescriptor(plugin);
    return execution;
  }

  static void set(MojoExecution execution, String name, String value) {
    Xpp3Dom child = new Xpp3Dom(name);
    child.setValue(value);
    execution.getConfiguration().addChild(child);
  }
}
