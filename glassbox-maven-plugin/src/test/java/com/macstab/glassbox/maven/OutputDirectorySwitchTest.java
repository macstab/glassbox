/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;

class OutputDirectorySwitchTest {

  private final MavenProject project = new MavenProject();
  private final MavenSession session = GlassBoxExtensionTest.session(project);

  @Test
  void aSystemPropertyCountsLikeTheCommandLine() {
    session.getSystemProperties().setProperty("skipTests", "true");

    assertTrue(OutputDirectorySwitch.property(session, project, "skipTests"));
  }

  @Test
  void theCommandLineBeatsASystemProperty() {
    session.getUserProperties().setProperty("skipTests", "false");
    session.getSystemProperties().setProperty("skipTests", "true");

    assertFalse(OutputDirectorySwitch.property(session, project, "skipTests"));
  }

  @Test
  void theProjectPropertiesComeLast() {
    project.getProperties().setProperty("skipTests", "true");
    assertTrue(OutputDirectorySwitch.property(session, project, "skipTests"));

    session.getSystemProperties().setProperty("skipTests", "false");
    assertFalse(OutputDirectorySwitch.property(session, project, "skipTests"));
  }

  @Test
  void trueIsReadInAnyCase() {
    session.getUserProperties().setProperty("skipTests", "TRUE");

    assertTrue(OutputDirectorySwitch.property(session, project, "skipTests"));
  }

  @Test
  void anUnsetPropertyIsFalse() {
    assertFalse(OutputDirectorySwitch.property(session, project, "skipTests"));
  }
}
