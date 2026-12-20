/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.Test;

class CompilerSettingsTest {

  private final MavenProject project = new MavenProject();
  private final MavenSession session = GlassBoxExtensionTest.session(project);
  private final Plugin compiler = new Plugin();

  CompilerSettingsTest() {
    compiler.setGroupId("org.apache.maven.plugins");
    compiler.setArtifactId("maven-compiler-plugin");
    project.getBuild().addPlugin(compiler);
  }

  @Test
  void theEncodingDefaultsToUtf8AndFollowsTheSourceEncodingProperty() {
    assertEquals(StandardCharsets.UTF_8, CompilerSettings.encoding(session, project));

    project.getProperties().setProperty("project.build.sourceEncoding", "ISO-8859-1");
    assertEquals(StandardCharsets.ISO_8859_1, CompilerSettings.encoding(session, project));
  }

  @Test
  void theCompilerPluginsOwnEncodingBeatsTheSourceEncodingProperty() {
    project.getProperties().setProperty("project.build.sourceEncoding", "ISO-8859-1");
    compiler.setConfiguration(configuration("encoding", "UTF-16"));

    assertEquals(StandardCharsets.UTF_16, CompilerSettings.encoding(session, project));
  }

  @Test
  void noLevelIsSetUnlessTheBuildSetsOne() {
    assertNull(CompilerSettings.sourceLevel(session, project));
  }

  @Test
  void theLevelComesFromReleaseThenSourceAndTheTestCounterpartsComeFirst() {
    project.getProperties().setProperty("maven.compiler.source", "1.8");
    assertEquals(8, CompilerSettings.sourceLevel(session, project));

    project.getProperties().setProperty("maven.compiler.release", "11");
    assertEquals(11, CompilerSettings.sourceLevel(session, project));

    compiler.setConfiguration(configuration("release", "17"));
    assertEquals(17, CompilerSettings.sourceLevel(session, project));

    project.getProperties().setProperty("maven.compiler.testRelease", "21");
    assertEquals(21, CompilerSettings.sourceLevel(session, project));
  }

  @Test
  void theTestCompileExecutionBeatsThePluginLevel() {
    compiler.setConfiguration(configuration("release", "17"));
    PluginExecution testCompile = new PluginExecution();
    testCompile.setGoals(List.of("testCompile"));
    testCompile.setConfiguration(configuration("testRelease", "11"));
    compiler.addExecution(testCompile);

    assertEquals(11, CompilerSettings.sourceLevel(session, project));
  }

  @Test
  void anUnparsableLevelCountsAsUnset() {
    compiler.setConfiguration(configuration("release", "${missing}"));
    assertNull(CompilerSettings.sourceLevel(session, project));
  }

  @Test
  void aLevelThatIsNoNumberCountsAsUnset() {
    compiler.setConfiguration(configuration("release", "seventeen"));
    assertNull(CompilerSettings.sourceLevel(session, project));

    compiler.setConfiguration(configuration("source", "1.x"));
    assertNull(CompilerSettings.sourceLevel(session, project));
  }

  @Test
  void withoutTheCompilerPluginOnlyThePropertiesCount() {
    MavenProject plain = new MavenProject();
    MavenSession plainSession = GlassBoxExtensionTest.session(plain);
    assertEquals(StandardCharsets.UTF_8, CompilerSettings.encoding(plainSession, plain));
    assertNull(CompilerSettings.sourceLevel(plainSession, plain));

    plain.getProperties().setProperty("maven.compiler.release", "21");
    plain.getProperties().setProperty("project.build.sourceEncoding", "ISO-8859-1");
    assertEquals(21, CompilerSettings.sourceLevel(plainSession, plain));
    assertEquals(StandardCharsets.ISO_8859_1, CompilerSettings.encoding(plainSession, plain));
  }

  private static Xpp3Dom configuration(String name, String value) {
    Xpp3Dom configuration = new Xpp3Dom("configuration");
    Xpp3Dom child = new Xpp3Dom(name);
    child.setValue(value);
    configuration.addChild(child);
    return configuration;
  }
}
