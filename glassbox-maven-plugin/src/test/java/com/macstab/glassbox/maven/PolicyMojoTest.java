/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PolicyMojoTest {

  @TempDir Path directory;

  @Test
  void aPolicyThatCannotBeWrittenFailsTheGoal() throws Exception {
    MavenProject project = new MavenProject();
    project.setArtifactId("shop");
    project.setVersion("1.0.0");
    project.setFile(directory.resolve("pom.xml").toFile());
    Path occupied = Files.writeString(directory.resolve("glassbox"), "a file, not a directory");
    PolicyMojo mojo = new PolicyMojo();
    mojo.project = project;
    mojo.workDirectory = occupied.toFile();

    MojoExecutionException e = assertThrows(MojoExecutionException.class, mojo::execute);

    assertEquals(
        "GlassBox: cannot write the policy " + occupied.resolve("policy.json"), e.getMessage());
  }
}
