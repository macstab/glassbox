/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

class AbstractGlassBoxMojoTest {

  @TempDir Path directory;

  @Test
  void testSourceRootsAreRelativeToTheProjectWithForwardSlashes() throws Exception {
    MavenProject project = new MavenProject();
    project.setArtifactId("shop");
    project.setVersion("1.0.0");
    project.setFile(directory.resolve("pom.xml").toFile());
    project.addTestCompileSourceRoot(directory.resolve("src").resolve("test").toString());
    AbstractGlassBoxMojo mojo =
        new AbstractGlassBoxMojo() {
          @Override
          public void execute() {}
        };
    mojo.project = project;

    assertEquals(List.of("src/test"), mojo.policy().testSourceRoots());
  }

  @Test
  void allowingGlassBoxInMainWritesGb0212AsAWarningUnlessTheUserSilencedIt() throws Exception {
    AbstractGlassBoxMojo mojo = mojo();
    assertEquals(Severity.ERROR, mojo.policy().severityOf(RuleId.GB0212));

    mojo.allowGlassBoxInMain = Boolean.TRUE;
    assertEquals(Severity.WARN, mojo.policy().severityOf(RuleId.GB0212));

    mojo.severities = Map.of("GB0212", "none");
    assertEquals(Severity.NONE, mojo.policy().severityOf(RuleId.GB0212));
  }

  private AbstractGlassBoxMojo mojo() {
    MavenProject project = new MavenProject();
    project.setArtifactId("shop");
    project.setVersion("1.0.0");
    project.setFile(directory.resolve("pom.xml").toFile());
    AbstractGlassBoxMojo mojo =
        new AbstractGlassBoxMojo() {
          @Override
          public void execute() {}
        };
    mojo.project = project;
    return mojo;
  }

  @Test
  void aPathInsideTheProjectIsRelative() {
    assertEquals(
        "src/main/java",
        AbstractGlassBoxMojo.location(directory, directory.resolve("src").resolve("main/java")));
  }

  @Test
  void aPathThatCannotBeRelativizedStaysAbsoluteInsteadOfThrowing() {
    // What Path.relativize refuses with an IllegalArgumentException: another kind of path here,
    // and a path on another drive on Windows.
    Path relative = Path.of("generated", "test-sources");

    assertEquals(
        relative.toAbsolutePath().toString().replace('\\', '/'),
        AbstractGlassBoxMojo.location(directory, relative));
  }
}
