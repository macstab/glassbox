/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.DefaultArtifact;
import org.apache.maven.artifact.handler.DefaultArtifactHandler;
import org.apache.maven.execution.AbstractExecutionListener;
import org.apache.maven.execution.ExecutionEvent;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;

class OutputDirectorySwitchTest {

  private final MavenProject project = new MavenProject();
  private final MavenSession session = GlassBoxExtensionTest.session(project);
  private final OutputDirectorySwitch listener = new OutputDirectorySwitch(null);

  @TempDir Path directory;

  private Path opened;
  private String original;

  @BeforeEach
  void prepare() throws Exception {
    opened = Files.createDirectory(directory.resolve("glassbox-classes"));
    original = directory.resolve("classes").toString();
    project.setFile(directory.resolve("pom.xml").toFile());
    project.getBuild().setOutputDirectory(original);
  }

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
    set(execution.getConfiguration(), "skipTests", "false");
    set(execution.getConfiguration(), "skip", "false");

    // Surefire runs the tests here, so GlassBox must insist on the opened classes.
    assertFalse(OutputDirectorySwitch.isTestExecutionSkipped(session, project, execution));
  }

  @Test
  void aLiteralTrueInThePomSkips() {
    MojoExecution execution = surefire();
    set(execution.getConfiguration(), "skip", "true");

    assertTrue(OutputDirectorySwitch.isTestExecutionSkipped(session, project, execution));
  }

  @Test
  void theExpressionThePluginDescriptorLeavesInAnUnsetParameterFollowsTheProperty() {
    MojoExecution execution = surefire();
    set(execution.getConfiguration(), "skipTests", "${skipTests}");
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

  @Test
  void theOutputDirectoryShowsTheOpenedClassesOnlyWhileTheTestCompileRuns() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution execution = testCompile();

    listener.mojoStarted(event(execution));
    assertEquals(opened.toString(), project.getBuild().getOutputDirectory());

    listener.mojoSucceeded(event(execution));
    assertEquals(original, project.getBuild().getOutputDirectory());
  }

  @Test
  void aFailedOrSkippedMojoRestoresTheOutputDirectoryToo() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution failed = testCompile();
    listener.mojoStarted(event(failed));
    listener.mojoFailed(event(failed));
    assertEquals(original, project.getBuild().getOutputDirectory());

    MojoExecution skipped = testCompile();
    listener.mojoStarted(event(skipped));
    assertEquals(opened.toString(), project.getBuild().getOutputDirectory());
    listener.mojoSkipped(event(skipped));
    assertEquals(original, project.getBuild().getOutputDirectory());
  }

  @Test
  void aFailedTestRunRestoresTheOutputDirectoryWithoutCoverageData() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution surefire = surefire();

    listener.mojoStarted(event(surefire));
    assertEquals(opened.toString(), project.getBuild().getOutputDirectory());
    listener.mojoFailed(event(surefire));

    assertEquals(original, project.getBuild().getOutputDirectory());
    assertNull(project.getContextValue(ContextKeys.COVERAGE_FAILURE));
  }

  @Test
  void otherMojosNeverSeeTheOpenedClasses() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution jar = execution("maven-jar-plugin", "jar");

    listener.mojoStarted(event(jar));

    assertEquals(original, project.getBuild().getOutputDirectory());
  }

  @Test
  void theTestCompilationJavacArgumentSaysScopeTest() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution execution = testCompile();
    Xpp3Dom arguments = new Xpp3Dom("compilerArgs");
    set(arguments, "arg", "-Xlint:-options");
    set(arguments, "arg", "-Xplugin:GlassBox policy=file:/p access=file:/a scope=main");
    execution.getConfiguration().addChild(arguments);

    listener.mojoStarted(event(execution));

    assertEquals("-Xlint:-options", arguments.getChild(0).getValue());
    assertEquals(
        "-Xplugin:GlassBox policy=file:/p access=file:/a scope=test",
        arguments.getChild(1).getValue());
  }

  @Test
  void failsafeRunsAgainstTheOpenedClassesAndTheParameterIsRestored() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution execution = failsafe();

    listener.mojoStarted(event(execution));
    Xpp3Dom classes = execution.getConfiguration().getChild("classesDirectory");
    assertEquals(opened.toString(), classes.getValue());

    listener.mojoSucceeded(event(execution));
    assertNull(classes.getValue());
  }

  @Test
  void aClassesDirectoryThePomSetsForFailsafeIsKept() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution execution = failsafe();
    set(execution.getConfiguration(), "classesDirectory", "/own/classes");

    listener.mojoStarted(event(execution));
    listener.mojoSucceeded(event(execution));

    assertEquals(
        "/own/classes", execution.getConfiguration().getChild("classesDirectory").getValue());
  }

  @Test
  void aClassesDirectoryThatIsTheOriginalOutputDirectoryIsReplacedAndPutBack() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    for (MojoExecution execution : new MojoExecution[] {failsafe(), surefire()}) {
      set(execution.getConfiguration(), "classesDirectory", original);

      listener.mojoStarted(event(execution));
      assertEquals(
          opened.toString(), execution.getConfiguration().getChild("classesDirectory").getValue());
      listener.mojoSucceeded(event(execution));

      assertEquals(original, execution.getConfiguration().getChild("classesDirectory").getValue());
    }
  }

  @Test
  void theOriginalOutputDirectoryIsRecognisedWhateverItsSpelling() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    for (String spelling : new String[] {"classes", "./classes", "x/../classes", original + "/."}) {
      MojoExecution execution = failsafe();
      set(execution.getConfiguration(), "classesDirectory", spelling);

      listener.mojoStarted(event(execution));

      assertEquals(
          opened.toString(),
          execution.getConfiguration().getChild("classesDirectory").getValue(),
          spelling);
      listener.mojoSucceeded(event(execution));
    }
  }

  @Test
  void anUnresolvedExpressionCountsAsUnset() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution execution = failsafe();
    set(execution.getConfiguration(), "classesDirectory", "${project.build.outputDirectory}");

    listener.mojoStarted(event(execution));

    assertEquals(
        opened.toString(), execution.getConfiguration().getChild("classesDirectory").getValue());
  }

  @Test
  void aDifferentClassesDirectoryIsKeptForSurefireToo() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution execution = surefire();
    set(execution.getConfiguration(), "classesDirectory", original + "-other");

    listener.mojoStarted(event(execution));

    assertEquals(
        original + "-other", execution.getConfiguration().getChild("classesDirectory").getValue());
  }

  @Test
  void aBlankClassesDirectoryIsFilledAndPutBack() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution execution = failsafe();
    set(execution.getConfiguration(), "classesDirectory", "");

    listener.mojoStarted(event(execution));
    assertEquals(
        opened.toString(), execution.getConfiguration().getChild("classesDirectory").getValue());
    listener.mojoFailed(event(execution));

    assertEquals("", execution.getConfiguration().getChild("classesDirectory").getValue());
  }

  @Test
  void aReplacedDependencyShowsItsCopyOnlyWhileTheTestsCompile() {
    Artifact dependency =
        new DefaultArtifact(
            "org.acme", "lib", "1.0", "compile", "jar", null, new DefaultArtifactHandler("jar"));
    File originalFile = directory.resolve("lib.jar").toFile();
    File copy = directory.resolve("lib-opened.jar").toFile();
    dependency.setFile(originalFile);
    project.setArtifacts(Set.of(dependency));
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    project.setContextValue(
        ContextKeys.REPLACED_ENTRIES,
        Map.of(originalFile.getAbsolutePath(), copy.getAbsolutePath()));
    MojoExecution execution = testCompile();

    listener.mojoStarted(event(execution));
    assertEquals(copy, dependency.getFile());
    listener.mojoSucceeded(event(execution));

    assertEquals(originalFile, dependency.getFile());
  }

  @Test
  void compilerFourCannotCompileTheTestsAgainstTheCopiesSoItFailsEarlyAndTouchesNothing() {
    Artifact dependency = replacedDependency();
    MojoExecution execution = testCompile("4.0.0-beta-4");

    IllegalStateException e =
        assertThrows(IllegalStateException.class, () -> listener.mojoStarted(event(execution)));

    assertTrue(e.getMessage().contains("maven-compiler-plugin 4.0.0-beta-4"), e.getMessage());
    assertTrue(e.getMessage().contains("@GlassBoxFor"), e.getMessage());
    assertTrue(e.getMessage().contains("maven-compiler-plugin 3.x"), e.getMessage());
    assertEquals(original, project.getBuild().getOutputDirectory());
    assertEquals(directory.resolve("lib.jar").toFile(), dependency.getFile());
  }

  @Test
  void compilerFourThatCompilesNothingNeedsNoCopies() {
    replacedDependency();
    session.getUserProperties().setProperty("maven.test.skip", "true");

    listener.mojoStarted(event(testCompile("4.0.0-beta-4")));

    assertEquals(opened.toString(), project.getBuild().getOutputDirectory());
  }

  @Test
  void compilerFourWithoutCopiesCompilesAgainstTheOpenedClasses() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution execution = testCompile("4.0.0-beta-4");

    listener.mojoStarted(event(execution));

    assertEquals(opened.toString(), project.getBuild().getOutputDirectory());
  }

  @Test
  void compilerThreeShowsTheCopiesToTheTestCompilation() {
    Artifact dependency = replacedDependency();

    listener.mojoStarted(event(testCompile("3.16.0")));

    assertEquals(directory.resolve("lib-opened.jar").toFile(), dependency.getFile());
  }

  private Artifact replacedDependency() {
    Artifact dependency =
        new DefaultArtifact(
            "org.acme", "lib", "1.0", "compile", "jar", null, new DefaultArtifactHandler("jar"));
    File originalFile = directory.resolve("lib.jar").toFile();
    dependency.setFile(originalFile);
    project.setArtifacts(Set.of(dependency));
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    project.setContextValue(
        ContextKeys.REPLACED_ENTRIES,
        Map.of(originalFile.getAbsolutePath(), directory.resolve("lib-opened.jar").toString()));
    return dependency;
  }

  @Test
  void runningATestGoalWithoutTransformFailsWithAClearMessage() {
    project.setContextValue(ContextKeys.ACTIVE, Boolean.TRUE);

    IllegalStateException e =
        assertThrows(IllegalStateException.class, () -> listener.mojoStarted(event(surefire())));

    assertTrue(e.getMessage().contains("glassbox:transform did not run"), e.getMessage());
    assertEquals(original, project.getBuild().getOutputDirectory());
  }

  @Test
  void withoutTransformNothingFailsWhereGlassBoxIsInactiveSkippedOrTheTestsAreSkipped() {
    // Not active: the project does not use GlassBox.
    listener.mojoStarted(event(surefire()));

    // transform ran but skipped itself.
    project.setContextValue(ContextKeys.ACTIVE, Boolean.TRUE);
    project.setContextValue(ContextKeys.TRANSFORM_SKIPPED, Boolean.TRUE);
    listener.mojoStarted(event(surefire()));

    // transform did not run, but the tests are skipped anyway.
    project.setContextValue(ContextKeys.TRANSFORM_SKIPPED, null);
    session.getUserProperties().setProperty("skipTests", "true");
    listener.mojoStarted(event(surefire()));
  }

  @Test
  void theOpenedDirectoryMustExistToBeShown() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, directory.resolve("gone").toString());
    project.setContextValue(ContextKeys.TRANSFORM_SKIPPED, Boolean.TRUE);

    listener.mojoStarted(event(testCompile()));

    assertEquals(original, project.getBuild().getOutputDirectory());
  }

  @Test
  void aTestRunWithoutConfigurationGetsOneForTheOpenedClassesAndLosesTheValueAfterwards() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution execution = surefire();
    execution.setConfiguration(null);

    assertFalse(OutputDirectorySwitch.isTestExecutionSkipped(session, project, execution));
    listener.mojoStarted(event(execution));
    Xpp3Dom classes = execution.getConfiguration().getChild("classesDirectory");
    assertEquals(opened.toString(), classes.getValue());

    listener.mojoSucceeded(event(execution));
    assertNull(classes.getValue());
    assertEquals(original, project.getBuild().getOutputDirectory());
  }

  @Test
  void aTestCompileWithoutConfigurationHasNoJavacArgumentToMark() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution execution = testCompile();
    execution.setConfiguration(null);

    listener.mojoStarted(event(execution));

    assertNull(execution.getConfiguration());
    assertEquals(opened.toString(), project.getBuild().getOutputDirectory());
  }

  @Test
  void aRelativeClassesDirectoryOfAProjectWithoutBasedirIsReadAgainstTheWorkingDirectory() {
    MavenProject noPom = new MavenProject();
    noPom.getBuild().setOutputDirectory(original);
    noPom.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    MojoExecution execution = failsafe();
    set(execution.getConfiguration(), "classesDirectory", "own-classes");
    ExecutionEvent event = event(noPom, execution);

    listener.mojoStarted(event);
    listener.mojoSucceeded(event);

    assertEquals(
        "own-classes", execution.getConfiguration().getChild("classesDirectory").getValue());
  }

  @Test
  void testCompilationOfAnActiveProjectWritesTheFinalTestRootsIntoThePolicy() throws Exception {
    Path policy = policyWithoutTestRoots();
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    project.addTestCompileSourceRoot(directory.resolve("src/it/java").toString());

    listener.mojoStarted(event(surefire()));
    assertFalse(Files.readString(policy).contains("src/it/java"));
    listener.mojoStarted(event(testCompile()));
    assertFalse(Files.readString(policy).contains("src/it/java"));

    project.setContextValue(ContextKeys.ACTIVE, Boolean.TRUE);
    listener.mojoStarted(event(testCompile()));

    assertTrue(Files.readString(policy).contains("\"src/it/java\""), Files.readString(policy));
    String refreshed = Files.readString(policy);
    listener.mojoStarted(event(testCompile()));
    assertEquals(refreshed, Files.readString(policy));
  }

  @Test
  void testCompilationRenewsTheCopyFirstAndAFailureToRenewItStopsTheBuild() {
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    List<String> calls = new ArrayList<>();
    project.setContextValue(
        ContextKeys.REFRESH,
        (TransformMojo.Refresh)
            () -> {
              calls.add(project.getBuild().getOutputDirectory());
              return true;
            });

    ExecutionEvent tests = event(surefire());
    listener.mojoStarted(tests);
    listener.mojoSkipped(tests);
    listener.mojoStarted(event(testCompile()));

    // Called once, for test compilation only, while the output directory is still the original.
    assertEquals(List.of(original), calls);

    project.setContextValue(
        ContextKeys.REFRESH,
        (TransformMojo.Refresh)
            () -> {
              throw new org.apache.maven.plugin.MojoFailureException("GlassBox: found 1 error(s)");
            });
    IllegalStateException e =
        assertThrows(IllegalStateException.class, () -> listener.mojoStarted(event(testCompile())));
    assertEquals("GlassBox: found 1 error(s)", e.getMessage());
  }

  @Test
  void aPolicyThatCannotBeReadDoesNotStopTheTestCompilation() throws Exception {
    Path policy = policyWithoutTestRoots();
    Files.writeString(policy, "{ not json");
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    project.setContextValue(ContextKeys.ACTIVE, Boolean.TRUE);
    MojoExecution execution = testCompile();

    listener.mojoStarted(event(execution));

    assertEquals(opened.toString(), project.getBuild().getOutputDirectory());
    assertEquals("{ not json", Files.readString(policy));
  }

  private Path policyWithoutTestRoots() throws Exception {
    project.getBuild().setDirectory(directory.resolve("target").toString());
    Path policy =
        Files.createDirectories(directory.resolve("target/glassbox")).resolve("policy.json");
    Files.writeString(policy, PolicyJson.write(Policy.builder().build()));
    return policy;
  }

  @Test
  void anEventWithoutAnExecutionOnlyReachesTheDelegate() {
    List<String> calls = new ArrayList<>();
    OutputDirectorySwitch forwarding =
        new OutputDirectorySwitch(
            new AbstractExecutionListener() {
              @Override
              public void mojoStarted(ExecutionEvent event) {
                calls.add("started");
              }

              @Override
              public void mojoSucceeded(ExecutionEvent event) {
                calls.add("succeeded");
              }

              @Override
              public void mojoFailed(ExecutionEvent event) {
                calls.add("failed");
              }

              @Override
              public void mojoSkipped(ExecutionEvent event) {
                calls.add("skipped");
              }
            });
    project.setContextValue(ContextKeys.OPENED_CLASSES, opened.toString());
    ExecutionEvent event = event(null);

    forwarding.mojoStarted(event);
    forwarding.mojoSucceeded(event);
    forwarding.mojoFailed(event);
    forwarding.mojoSkipped(event);

    assertEquals(List.of("started", "succeeded", "failed", "skipped"), calls);
    assertEquals(original, project.getBuild().getOutputDirectory());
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

  static MojoExecution testCompile(String version) {
    MojoExecution execution = testCompile();
    execution.getMojoDescriptor().getPluginDescriptor().setVersion(version);
    return execution;
  }

  private static MojoExecution execution(String artifactId, String goal) {
    MojoDescriptor descriptor = new MojoDescriptor();
    descriptor.setGoal(goal);
    PluginDescriptor plugin = new PluginDescriptor();
    plugin.setGroupId("org.apache.maven.plugins");
    plugin.setArtifactId(artifactId);
    descriptor.setPluginDescriptor(plugin);
    MojoExecution execution = new MojoExecution(descriptor);
    execution.setConfiguration(new Xpp3Dom("configuration"));
    return execution;
  }

  private ExecutionEvent event(MojoExecution execution) {
    return event(project, execution);
  }

  private ExecutionEvent event(MavenProject project, MojoExecution execution) {
    return new ExecutionEvent() {
      @Override
      public Type getType() {
        return Type.MojoStarted;
      }

      @Override
      public MavenSession getSession() {
        return session;
      }

      @Override
      public MavenProject getProject() {
        return project;
      }

      @Override
      public MojoExecution getMojoExecution() {
        return execution;
      }

      @Override
      public Exception getException() {
        return null;
      }
    };
  }

  private static void set(Xpp3Dom parent, String name, String value) {
    Xpp3Dom child = new Xpp3Dom(name);
    child.setValue(value);
    parent.addChild(child);
  }
}
