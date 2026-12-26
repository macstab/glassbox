/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;

class DisabledChecksTest {

  @Test
  void eachWarningIsLoggedOncePerProject() {
    MavenProject project = new MavenProject();
    MavenProject other = new MavenProject();
    List<String> logged = new ArrayList<>();

    DisabledChecks.warnOnce(project, DisabledChecks.LEAK_CHECK, logged::add);
    DisabledChecks.warnOnce(project, DisabledChecks.LEAK_CHECK, logged::add);
    DisabledChecks.warnOnce(project, DisabledChecks.TEST_API_CHECK, logged::add);
    DisabledChecks.warnOnce(other, DisabledChecks.LEAK_CHECK, logged::add);

    assertEquals(
        List.of(
            DisabledChecks.LEAK_CHECK, DisabledChecks.TEST_API_CHECK, DisabledChecks.LEAK_CHECK),
        logged);
  }
}
