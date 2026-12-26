/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.apache.maven.MavenExecutionException;
import org.apache.maven.execution.DefaultMavenExecutionRequest;
import org.apache.maven.execution.DefaultMavenExecutionResult;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;
import org.apache.maven.rtinfo.RuntimeInformation;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.Test;

class GlassBoxExtensionTest {

  @Test
  void booleansAreReadTheWayMavenReadsThem() {
    assertTrue(Settings.isTrue("true"));
    assertTrue(Settings.isTrue("TRUE"));
    assertTrue(Settings.isTrue("True"));
    assertFalse(Settings.isTrue("false"));
    assertFalse(Settings.isTrue("yes"));
    assertFalse(Settings.isTrue(null));
  }

  @Test
  void transformWithoutAnyExecutionIsNotBound() {
    Plugin plugin = plugin(execution("verify", null));

    assertEquals(
        "its transform goal is not bound to any phase",
        BindingGuard.transformBindingProblem(plugin));
  }

  @Test
  void transformOnlyInPhaseNoneIsReported() {
    Plugin plugin = plugin(execution("transform", "none"), execution("verify", null));

    assertEquals(
        "its transform goal is bound to phase none on every execution",
        BindingGuard.transformBindingProblem(plugin));
  }

  @Test
  void oneBoundTransformExecutionIsEnough() {
    assertNull(
        BindingGuard.transformBindingProblem(
            plugin(execution("transform", "none"), execution("transform", null))));
    assertNull(
        BindingGuard.transformBindingProblem(plugin(execution("transform", "process-classes"))));
  }

  @Test
  void aTestCompilingBuildWithoutTransformFailsWithTheBinding() {
    MavenProject project = project(plugin(execution("verify", null)));

    MavenExecutionException e =
        assertThrows(
            MavenExecutionException.class,
            () -> maven("3.9.16").afterProjectsRead(session(project, "verify")));

    assertTrue(
        e.getMessage().contains("its transform goal is not bound to any phase"), e.getMessage());
    assertFalse(e.getMessage().contains("did not run"), e.getMessage());
  }

  @Test
  void aPomPackagingProjectNeedsNeitherTransformNorVerifyBound() throws Exception {
    MavenProject project = project(plugin());
    project.setPackaging("pom");

    maven("3.9.16").afterProjectsRead(session(project, "verify"));
    maven("4.0.0-rc-7").afterProjectsRead(session(project, "all"));

    assertEquals(Boolean.TRUE, project.getContextValue(ContextKeys.ACTIVE));
  }

  @Test
  void mavenFourAggregatePhasesNeedTheVerifyBindingToo() {
    for (String goal : List.of("all", "build", "before:all", "after:package", "at:deploy")) {
      MavenProject project = project(plugin(execution("transform", null)));

      MavenExecutionException e =
          assertThrows(
              MavenExecutionException.class,
              () -> maven("4.0.0-rc-7").afterProjectsRead(session(project, goal)),
              goal);

      assertTrue(e.getMessage().contains("its verify goal is not bound to any phase"), goal);
    }
  }

  @Test
  void mavenFourAggregatePhasesNeedTheTransformBindingToo() {
    for (String goal : List.of("all", "unit-test", "after:test-compile")) {
      MavenProject project = project(plugin(execution("verify", null)));

      MavenExecutionException e =
          assertThrows(
              MavenExecutionException.class,
              () -> maven("4.0.0-rc-7").afterProjectsRead(session(project, goal)),
              goal);

      assertTrue(e.getMessage().contains("its transform goal is not bound to any phase"), goal);
    }
  }

  @Test
  void mavenFourPhasesBeforeTheTestsAndThePackageNeedNothing() throws Exception {
    for (String goal :
        List.of(
            "sources", "resources", "ready", "test-sources", "test-resources", "before:ready")) {
      MavenProject project = project(plugin());

      maven("4.0.0-rc-7").afterProjectsRead(session(project, goal));
    }
  }

  @Test
  void preparePackageBuildsAnArchiveOnMavenFourOnly() throws Exception {
    MavenProject four = project(plugin(execution("transform", null)));
    assertThrows(
        MavenExecutionException.class,
        () -> maven("4.0.0-rc-7").afterProjectsRead(session(four, "prepare-package")));

    MavenProject three = project(plugin(execution("transform", null)));
    maven("3.9.16").afterProjectsRead(session(three, "prepare-package"));
  }

  @Test
  void theMissingVerifyBindingNamesTheRightPhaseForTheBuilder() {
    MavenProject concurrent = project(plugin(execution("transform", null)));
    MavenProject usual = project(plugin(execution("transform", null)));

    MavenExecutionException onConcurrent =
        assertThrows(
            MavenExecutionException.class,
            () ->
                maven("4.0.0-rc-7")
                    .afterProjectsRead(sessionOf(concurrent, "concurrent", "install")));
    MavenExecutionException onOthers =
        assertThrows(
            MavenExecutionException.class,
            () -> maven("3.9.16").afterProjectsRead(sessionOf(usual, "singlethreaded", "install")));

    // The concurrent builder refuses an explicit phase verify, so the advice must not give it.
    assertFalse(onConcurrent.getMessage().contains("to phase verify"), onConcurrent.getMessage());
    assertTrue(onConcurrent.getMessage().contains("after:package"), onConcurrent.getMessage());
    assertTrue(onOthers.getMessage().contains("to phase verify"), onOthers.getMessage());
  }

  @Test
  void aBuildThatNeverCompilesTestsNeedsNoTransform() throws Exception {
    MavenProject project = project(plugin(execution("verify", null)));

    maven("3.9.16").afterProjectsRead(session(project, "compile"));
    maven("3.9.16").afterProjectsRead(session(project, "clean"));
  }

  @Test
  void policyAndFingerprintAreBoundWhenThePomBindsNeither() throws Exception {
    Plugin plugin = plugin(execution("transform", null), execution("verify", null));
    MavenProject project = project(plugin);

    maven("3.9.16").afterProjectsRead(session(project, "compile"));

    assertEquals("initialize", boundPhase(plugin, "policy"));
    assertEquals("process-sources", boundPhase(plugin, "fingerprint"));
  }

  @Test
  void aPolicyTheProjectBindsItselfIsLeftAloneEvenInPhaseNone() throws Exception {
    PluginExecution own = execution("policy", "none");
    Plugin plugin = plugin(own, execution("transform", null));
    MavenProject project = project(plugin);

    maven("3.9.16").afterProjectsRead(session(project, "compile"));

    assertEquals(
        1, plugin.getExecutions().stream().filter(e -> e.getGoals().contains("policy")).count());
    assertEquals("none", own.getPhase());
  }

  @Test
  void theAddedPolicyCarriesThePluginLevelConfiguration() throws Exception {
    Plugin plugin = plugin(execution("transform", null));
    MavenProject project = project(plugin);

    maven("3.9.16").afterProjectsRead(session(project, "compile"));

    PluginExecution added =
        plugin.getExecutions().stream()
            .filter(e -> e.getGoals().contains("policy"))
            .findFirst()
            .orElseThrow();
    assertEquals("false", ((Xpp3Dom) added.getConfiguration()).getChild("javacPlugin").getValue());
  }

  @Test
  void theAddedExecutionsCarryTheSettingsOfTheProjectsGlassBoxExecution() throws Exception {
    PluginExecution own = execution("transform", null);
    own.setConfiguration(configuration("requiredAudit", "ticket"));
    Plugin plugin = plugin(own, execution("verify", null));
    MavenProject project = project(plugin);

    maven("3.9.16").afterProjectsRead(session(project, "compile"));

    for (String goal : List.of("policy", "fingerprint")) {
      Xpp3Dom added = addedConfiguration(plugin, goal);
      assertEquals("ticket", added.getChild("requiredAudit").getValue());
      // The plugin-level settings stay.
      assertEquals("false", added.getChild("javacPlugin").getValue());
    }
  }

  @Test
  void theAddedExecutionsReplaceAPluginLevelSettingTheExecutionOverrides() throws Exception {
    PluginExecution own = execution("transform", null);
    own.setConfiguration(configuration("severities", "execution"));
    Plugin plugin = plugin(own);
    Xpp3Dom pluginLevel = configuration("severities", "plugin");
    pluginLevel.addChild(((Xpp3Dom) plugin.getConfiguration()).getChild("javacPlugin"));
    plugin.setConfiguration(pluginLevel);
    MavenProject project = project(plugin);

    maven("3.9.16").afterProjectsRead(session(project, "compile"));

    Xpp3Dom added = addedConfiguration(plugin, "policy");
    assertEquals(1, added.getChildren("severities").length);
    assertEquals("execution", added.getChild("severities").getValue());
  }

  @Test
  void theAddedExecutionsRunWhereAnExecutionKeepsGlassBoxOnDespiteTheCommandLine()
      throws Exception {
    PluginExecution own = execution("transform", null);
    own.setConfiguration(configuration("skip", "false"));
    Plugin plugin = plugin(own, execution("verify", null));
    plugin.setConfiguration(configuration("skip", "true"));
    MavenProject project = project(plugin);
    MavenSession session = session(project, "compile");
    session.getUserProperties().setProperty("glassbox.skip", "true");

    maven("3.9.16").afterProjectsRead(session);

    for (String goal : List.of("policy", "fingerprint")) {
      assertEquals("false", addedConfiguration(plugin, goal).getChild("skip").getValue());
    }
  }

  @Test
  void aPluginWithoutAnyConfigurationStillGetsTheExecutionsSettings() throws Exception {
    PluginExecution own = execution("transform", null);
    own.setConfiguration(configuration("requiredAudit", "ticket"));
    Plugin plugin = plugin(own);
    plugin.setConfiguration(null);
    MavenProject project = project(plugin);

    maven("3.9.16").afterProjectsRead(session(project, "compile"));

    assertEquals(
        "ticket", addedConfiguration(plugin, "policy").getChild("requiredAudit").getValue());
  }

  @Test
  void aSkipOfOneExecutionIsNoConflictAndDoesNotReachTheAddedOnes() throws Exception {
    PluginExecution verify = execution("verify", null);
    verify.setConfiguration(configuration("skip", "true"));
    Plugin plugin = plugin(execution("transform", null), verify);
    MavenProject project = project(plugin);

    maven("3.9.16").afterProjectsRead(session(project, "compile"));

    assertEquals("false", addedConfiguration(plugin, "policy").getChild("skip").getValue());
  }

  @Test
  void anExecutionThatKeepsThePluginLevelSettingsDoesNotBlockAnotherOnesSettings()
      throws Exception {
    PluginExecution own = execution("transform", null);
    own.setConfiguration(configuration("testClasses", "{class}Test"));
    PluginExecution verify = execution("verify", null);
    verify.setConfiguration(configuration("failOnLeak", "true"));
    Plugin plugin = plugin(own, verify);
    MavenProject project = project(plugin);

    maven("3.9.16").afterProjectsRead(session(project, "compile"));

    assertEquals(
        "{class}Test", addedConfiguration(plugin, "policy").getChild("testClasses").getValue());
  }

  @Test
  void executionsThatAgreeOnTheSettingsNeedNoChoice() throws Exception {
    PluginExecution transform = execution("transform", null);
    transform.setConfiguration(configuration("testClasses", "{class}Test"));
    PluginExecution verify = execution("verify", null);
    verify.setConfiguration(configuration("testClasses", "{class}Test"));
    Plugin plugin = plugin(transform, verify);
    MavenProject project = project(plugin);

    maven("3.9.16").afterProjectsRead(session(project, "compile"));

    assertEquals(
        "{class}Test", addedConfiguration(plugin, "policy").getChild("testClasses").getValue());
  }

  @Test
  void executionsThatConfigureThePolicyDifferentlyFailTheBuild() {
    PluginExecution transform = execution("transform", null);
    transform.setConfiguration(configuration("requiredAudit", "ticket"));
    PluginExecution verify = execution("verify", null);
    verify.setConfiguration(configuration("requiredAudit", "risk"));
    MavenProject project = project(plugin(transform, verify));

    MavenExecutionException e =
        assertThrows(
            MavenExecutionException.class,
            () -> maven("3.9.16").afterProjectsRead(session(project, "compile")));

    assertTrue(e.getMessage().contains("transform-null"), e.getMessage());
    assertTrue(e.getMessage().contains("verify-null"), e.getMessage());
    assertTrue(e.getMessage().contains("shop"), e.getMessage());
    assertTrue(e.getMessage().contains("plugin-level <configuration>"), e.getMessage());
  }

  @Test
  void theSameSeveritiesInAnotherOrderAreNoConflict() throws Exception {
    PluginExecution transform = execution("transform", null);
    transform.setConfiguration(severities("GB0301", "warn", "GB0302", "info"));
    PluginExecution verify = execution("verify", null);
    verify.setConfiguration(severities("GB0302", "info", "GB0301", "warn"));
    Plugin plugin = plugin(transform, verify);

    maven("3.9.16").afterProjectsRead(session(project(plugin), "compile"));

    Xpp3Dom added = addedConfiguration(plugin, "policy").getChild("severities");
    assertEquals("warn", added.getChild("GB0301").getValue());
    assertEquals("info", added.getChild("GB0302").getValue());
  }

  @Test
  void aSeverityWithAnotherLevelIsAConflict() {
    assertSeveritiesConflict(
        severities("GB0301", "warn", "GB0302", "info"),
        severities("GB0302", "info", "GB0301", "error"));
  }

  @Test
  void aSeverityOfAnotherRuleIsAConflict() {
    assertSeveritiesConflict(
        severities("GB0301", "warn", "GB0302", "info"),
        severities("GB0301", "warn", "GB0303", "info"));
  }

  @Test
  void anAdditionalSeverityIsAConflict() {
    assertSeveritiesConflict(
        severities("GB0301", "warn"), severities("GB0301", "warn", "GB0302", "info"));
  }

  private void assertSeveritiesConflict(Xpp3Dom first, Xpp3Dom second) {
    PluginExecution transform = execution("transform", null);
    transform.setConfiguration(first);
    PluginExecution verify = execution("verify", null);
    verify.setConfiguration(second);
    MavenProject project = project(plugin(transform, verify));

    MavenExecutionException e =
        assertThrows(
            MavenExecutionException.class,
            () -> maven("3.9.16").afterProjectsRead(session(project, "compile")));

    assertTrue(e.getMessage().contains("configure the policy of shop differently"), e.getMessage());
  }

  private static Xpp3Dom severities(String... ruleAndLevel) {
    Xpp3Dom severities = new Xpp3Dom("severities");
    for (int i = 0; i < ruleAndLevel.length; i += 2) {
      Xpp3Dom severity = new Xpp3Dom(ruleAndLevel[i]);
      severity.setValue(ruleAndLevel[i + 1]);
      severities.addChild(severity);
    }
    Xpp3Dom configuration = new Xpp3Dom("configuration");
    configuration.addChild(severities);
    return configuration;
  }

  @Test
  void everyMojoParameterIsEitherPassedToTheAddedExecutionsOrKnownNotToBeAPolicySetting() {
    Set<String> notPolicy =
        Set.of("project", "openedClasses", "workDirectory", "skip", "javacPlugin");
    Set<String> declared = new TreeSet<>();
    for (Field field : AbstractGlassBoxMojo.class.getDeclaredFields()) {
      // Every field of the class is a mojo parameter.
      if (!notPolicy.contains(field.getName())) {
        declared.add(field.getName());
      }
    }

    assertEquals(declared, new TreeSet<>(BindingGuard.POLICY_PARAMETERS));
  }

  private static Xpp3Dom addedConfiguration(Plugin plugin, String goal) {
    return (Xpp3Dom)
        plugin.getExecutions().stream()
            .filter(e -> e.getId().equals("glassbox-" + goal))
            .findFirst()
            .orElseThrow()
            .getConfiguration();
  }

  private static String boundPhase(Plugin plugin, String goal) {
    return plugin.getExecutions().stream()
        .filter(e -> e.getGoals().contains(goal))
        .map(PluginExecution::getPhase)
        .findFirst()
        .orElse(null);
  }

  @Test
  void aSkippedProjectIsLeftAloneWhateverCaseSkipIsWrittenIn() throws Exception {
    Plugin plugin = plugin(execution("verify", null));
    plugin.setConfiguration(configuration("skip", "TRUE"));
    MavenProject project = project(plugin);

    maven("3.9.16").afterProjectsRead(session(project, "verify"));

    assertNull(project.getContextValue(ContextKeys.ACTIVE));
  }

  @Test
  void aSkipSetInThePomBeatsTheCommandLine() throws Exception {
    Plugin plugin = plugin(execution("verify", null));
    plugin.setConfiguration(configuration("skip", "false"));
    MavenProject project = project(plugin);
    MavenSession session = session(project, "compile");
    session.getUserProperties().setProperty("glassbox.skip", "true");

    maven("3.9.16").afterProjectsRead(session);

    // Maven hands the mojo the POM's false too, so the extension must not treat GlassBox as off.
    assertEquals(Boolean.TRUE, project.getContextValue(ContextKeys.ACTIVE));
  }

  @Test
  void aSkipFalseOnTheExecutionKeepsTheProjectActiveDespiteTheCommandLine() throws Exception {
    // Maven hands policy, transform and verify of this execution skip = false (the execution's
    // value beats -Dglassbox.skip=true), so they all run; transform then needs the extension.
    PluginExecution execution = execution("transform", null);
    execution.setGoals(List.of("policy", "transform", "verify"));
    execution.setConfiguration(configuration("skip", "false"));
    MavenProject project = project(plugin(execution));
    MavenSession session = session(project, "verify");
    session.getUserProperties().setProperty("glassbox.skip", "true");

    maven("3.9.16").afterProjectsRead(session);

    assertEquals(Boolean.TRUE, project.getContextValue(ContextKeys.ACTIVE));
  }

  @Test
  void anExecutionSkipFalseBeatsAPluginLevelSkipTrue() throws Exception {
    PluginExecution execution = execution("transform", null);
    execution.setConfiguration(configuration("skip", "false"));
    Plugin plugin = plugin(execution, execution("verify", null));
    plugin.setConfiguration(configuration("skip", "true"));
    MavenProject project = project(plugin);

    maven("3.9.16").afterProjectsRead(session(project, "compile"));

    assertEquals(Boolean.TRUE, project.getContextValue(ContextKeys.ACTIVE));
    assertNull(project.getContextValue(ContextKeys.SKIPPED));
  }

  @Test
  void aProjectIsSkippedOnlyWhenEveryExecutionResolvesSkipToTrue() throws Exception {
    PluginExecution transform = execution("transform", null);
    transform.setConfiguration(configuration("skip", "true"));
    MavenProject project = project(plugin(transform, execution("verify", null)));
    MavenSession session = session(project, "compile");
    session.getUserProperties().setProperty("glassbox.skip", "true");

    maven("3.9.16").afterProjectsRead(session);

    assertNull(project.getContextValue(ContextKeys.ACTIVE));
    assertEquals(Boolean.TRUE, project.getContextValue(ContextKeys.SKIPPED));
  }

  @Test
  void anUndefinedExpressionInSkipCountsAsFalseLikeMavenReadsIt() throws Exception {
    Plugin plugin = plugin(execution("verify", null));
    plugin.setConfiguration(configuration("skip", "${undefinedProperty}"));
    MavenProject project = project(plugin);
    MavenSession session = session(project, "compile");
    session.getUserProperties().setProperty("glassbox.skip", "true");

    maven("3.9.16").afterProjectsRead(session);

    assertEquals(Boolean.TRUE, project.getContextValue(ContextKeys.ACTIVE));
  }

  @Test
  void aVerifyExecutionTheCommandLineSkipsIsNoBindingWhenAnotherExecutionKeepsGlassBoxOn() {
    PluginExecution transform = execution("transform", null);
    transform.setConfiguration(configuration("skip", "false"));
    MavenProject project = project(plugin(transform, execution("verify", null)));
    MavenSession session = session(project, "verify");
    session.getUserProperties().setProperty("glassbox.skip", "true");

    MavenExecutionException e =
        assertThrows(
            MavenExecutionException.class, () -> maven("3.9.16").afterProjectsRead(session));

    assertTrue(e.getMessage().contains("skipped on every execution"), e.getMessage());
  }

  @Test
  void theExtensionWarnsAboutChecksTheBuildTurnsOffSoVerifyDoesNotRepeatIt() throws Exception {
    MavenProject off = project(plugin(execution("verify", null)));
    MavenSession session = session(off, "compile");
    session.getUserProperties().setProperty("glassbox.failOnLeak", "false");
    session.getUserProperties().setProperty("glassbox.allowGlassBoxInMain", "true");

    maven("3.9.16").afterProjectsRead(session);

    List<String> later = new ArrayList<>();
    DisabledChecks.warnOnce(off, DisabledChecks.LEAK_CHECK, later::add);
    DisabledChecks.warnOnce(off, DisabledChecks.TEST_API_CHECK, later::add);
    assertEquals(List.of(), later);
  }

  @Test
  void theExtensionLeavesChecksThatStayOnUnmentioned() throws Exception {
    MavenProject on = project(plugin(execution("verify", null)));
    MavenSession session = session(on, "compile");
    session.getUserProperties().setProperty("glassbox.allowGlassBoxInMain", "false");

    maven("3.9.16").afterProjectsRead(session);

    List<String> later = new ArrayList<>();
    DisabledChecks.warnOnce(on, DisabledChecks.LEAK_CHECK, later::add);
    DisabledChecks.warnOnce(on, DisabledChecks.TEST_API_CHECK, later::add);
    assertEquals(List.of(DisabledChecks.LEAK_CHECK, DisabledChecks.TEST_API_CHECK), later);
  }

  @Test
  void anotherCompilerIdIsDetectedOnlyWhereTheJavacPluginIsAdded() throws Exception {
    Plugin plugin = plugin(execution("verify", null));
    plugin.setConfiguration(configuration("javacPlugin", "true"));
    MavenProject project = project(plugin);
    Plugin compiler = new Plugin();
    compiler.setGroupId("org.apache.maven.plugins");
    compiler.setArtifactId("maven-compiler-plugin");
    compiler.setConfiguration(configuration("compilerId", "eclipse"));
    project.getBuild().addPlugin(compiler);
    MavenSession session = session(project, "compile");

    maven("3.9.16").afterProjectsRead(session);

    // The argument is still added; ECJ ignores it, and the extension has warned about that.
    assertEquals(List.of("eclipse"), JavacPluginInjector.otherCompilers(session, project));
    assertTrue(compiler.getConfiguration().toString().contains("-Xplugin:GlassBox"));
  }

  @Test
  void aSkipOnTheCommandLineAppliesWhereThePomLeavesItUnset() throws Exception {
    MavenProject project = project(plugin(execution("verify", null)));
    MavenSession session = session(project, "compile");
    session.getUserProperties().setProperty("glassbox.skip", "true");

    maven("3.9.16").afterProjectsRead(session);

    assertNull(project.getContextValue(ContextKeys.ACTIVE));
  }

  @Test
  void settingsComeFromSystemPropertiesToo() {
    Plugin plugin = plugin();
    MavenProject project = project(plugin);
    MavenSession session = session(project);
    session.getSystemProperties().setProperty("glassbox.skip", "true");

    assertEquals("true", Settings.value(session, project, plugin, null, "skip"));
  }

  @Test
  void mavenFourStartsWithTheMajorVersionWhateverTheQualifier() {
    assertTrue(GlassBoxExtension.isMaven4("4.0.0-rc-7"));
    assertTrue(GlassBoxExtension.isMaven4("4.0.0-alpha-1"));
    assertTrue(GlassBoxExtension.isMaven4("4.1.0"));
    assertTrue(GlassBoxExtension.isMaven4("10.0.0"));
    assertFalse(GlassBoxExtension.isMaven4("3.9.16"));
    assertFalse(GlassBoxExtension.isMaven4("rc-4"));
    assertFalse(GlassBoxExtension.isMaven4(null));
  }

  @Test
  void aVersionOfDigitsOnlyIsReadWhole() {
    assertTrue(GlassBoxExtension.isMaven4("4"));
    assertTrue(GlassBoxExtension.isMaven4("40"));
    assertFalse(GlassBoxExtension.isMaven4("3"));
  }

  @Test
  void theConcurrentBuilderOfMavenFourBindsVerifyAfterPackage() throws Exception {
    PluginExecution verify = execution("verify", null);
    MavenProject project = project(plugin(execution("transform", null), verify));

    maven("4.0.0-rc-7").afterProjectsRead(sessionOf(project, "concurrent", "install"));

    assertEquals("after:package", verify.getPhase());
  }

  @Test
  void theConcurrentBuilderOfMavenFourIsRememberedForTheProject() throws Exception {
    MavenProject concurrent =
        project(plugin(execution("transform", null), execution("verify", null)));
    MavenProject multithreaded =
        project(plugin(execution("transform", null), execution("verify", null)));
    MavenProject mavenThree =
        project(plugin(execution("transform", null), execution("verify", null)));

    maven("4.0.0").afterProjectsRead(sessionOf(concurrent, "concurrent", "install"));
    maven("4.0.0").afterProjectsRead(sessionOf(multithreaded, "multithreaded", "install"));
    maven("3.9.16").afterProjectsRead(sessionOf(mavenThree, "concurrent", "install"));

    assertEquals(Boolean.TRUE, concurrent.getContextValue(ContextKeys.CONCURRENT_SESSION));
    assertNull(multithreaded.getContextValue(ContextKeys.CONCURRENT_SESSION));
    assertNull(mavenThree.getContextValue(ContextKeys.CONCURRENT_SESSION));
  }

  @Test
  void aVerifyGoalSharingItsExecutionMovesToAnExecutionOfItsOwn() throws Exception {
    PluginExecution shared = new PluginExecution();
    shared.setId("default");
    shared.setGoals(new ArrayList<>(List.of("policy", "transform", "verify")));
    shared.setConfiguration(configuration("failOnLeak", "true"));
    Plugin plugin = plugin(shared);
    MavenProject project = project(plugin);

    maven("4.0.0").afterProjectsRead(sessionOf(project, "concurrent", "install"));

    assertEquals(List.of("policy", "transform"), shared.getGoals());
    assertNull(shared.getPhase());
    PluginExecution moved =
        plugin.getExecutions().stream()
            .filter(e -> e.getGoals().equals(List.of("verify")))
            .findFirst()
            .orElseThrow();
    assertEquals("after:package", moved.getPhase());
    assertEquals("true", ((Xpp3Dom) moved.getConfiguration()).getChild("failOnLeak").getValue());
  }

  @Test
  void theExecutionOfAMovedVerifyGoalNeverClashesWithAnExistingId() throws Exception {
    PluginExecution shared = new PluginExecution();
    shared.setId("default");
    shared.setGoals(new ArrayList<>(List.of("transform", "verify")));
    PluginExecution taken = execution("transform", null);
    taken.setId("default-verify");
    Plugin plugin = plugin(shared, taken);
    MavenProject project = project(plugin);

    maven("4.0.0").afterProjectsRead(sessionOf(project, "concurrent", "install"));

    List<String> ids = plugin.getExecutions().stream().map(PluginExecution::getId).toList();
    assertEquals(ids.size(), ids.stream().distinct().count(), ids.toString());
    assertTrue(
        plugin.getExecutions().stream()
            .anyMatch(e -> e.getGoals().equals(List.of("verify")) && e != taken));
  }

  @Test
  void mavenThreeAndTheOtherBuildersOfMavenFourKeepTheDefaultPhase() throws Exception {
    PluginExecution onMavenThree = execution("verify", null);
    maven("3.9.16")
        .afterProjectsRead(
            sessionOf(
                project(plugin(execution("transform", null), onMavenThree)),
                "concurrent",
                "install"));
    PluginExecution defaultBuilder = execution("verify", null);
    maven("4.0.0-rc-7")
        .afterProjectsRead(
            sessionOf(
                project(plugin(execution("transform", null), defaultBuilder)),
                "multithreaded",
                "install"));
    PluginExecution unknown = execution("verify", null);
    maven(null)
        .afterProjectsRead(
            sessionOf(
                project(plugin(execution("transform", null), unknown)), "concurrent", "install"));

    assertNull(onMavenThree.getPhase());
    assertNull(defaultBuilder.getPhase());
    assertNull(unknown.getPhase());
  }

  @Test
  void anExplicitPhaseThatDoesNotFollowThePackageFailsTheConcurrentBuild() {
    MavenProject project =
        project(plugin(execution("transform", null), execution("verify", "verify")));

    MavenExecutionException e =
        assertThrows(
            MavenExecutionException.class,
            () ->
                maven("4.0.0-rc-7").afterProjectsRead(sessionOf(project, "concurrent", "install")));

    assertTrue(e.getMessage().contains("bound to phase verify"), e.getMessage());
    assertTrue(e.getMessage().contains("concurrent builder"), e.getMessage());
    assertTrue(e.getMessage().contains("after:package"), e.getMessage());
    assertTrue(e.getMessage().contains("without -b concurrent"), e.getMessage());
  }

  @Test
  void anExplicitPhaseOnlyWarnsUnderTheConcurrentBuildWithFailOnLeakOff() throws Exception {
    PluginExecution verify = execution("verify", "verify");
    Plugin plugin = plugin(execution("transform", null), verify);
    Xpp3Dom failOnLeak = new Xpp3Dom("failOnLeak");
    failOnLeak.setValue("false");
    ((Xpp3Dom) plugin.getConfiguration()).addChild(failOnLeak);
    MavenProject project = project(plugin);

    maven("4.0.0-rc-7").afterProjectsRead(sessionOf(project, "concurrent", "install"));

    // The same project fails without the switch (see the test above); here the phase is left as
    // written, and the leak check is the author's to take care of.
    assertEquals("verify", verify.getPhase());
  }

  @Test
  void aVerifyExecutionWithFailOnLeakOffOnlyWarnsAboutAMissingBinding() throws Exception {
    PluginExecution verify = execution("verify", "none");
    verify.setConfiguration(configuration("failOnLeak", "false"));
    MavenProject project = project(plugin(execution("transform", null), verify));

    maven("3.9.16").afterProjectsRead(session(project, "verify"));
  }

  @Test
  void aVerifyExecutionWithFailOnLeakOnStillFailsAMissingBinding() {
    PluginExecution verify = execution("verify", "none");
    verify.setConfiguration(configuration("failOnLeak", "true"));
    Plugin plugin = plugin(execution("transform", null), verify);
    ((Xpp3Dom) plugin.getConfiguration()).addChild(configuration("failOnLeak", "false"));
    MavenProject project = project(plugin);

    assertThrows(
        MavenExecutionException.class,
        () -> maven("3.9.16").afterProjectsRead(session(project, "verify")));
  }

  @Test
  void theExecutionsFailOnLeakWinsOverThePluginLevelOne() {
    PluginExecution off = execution("verify", null);
    off.setConfiguration(configuration("failOnLeak", "false"));
    PluginExecution on = execution("verify", "verify");
    on.setConfiguration(configuration("failOnLeak", "true"));
    Plugin plugin = plugin(off, on);
    Xpp3Dom pluginLevel = new Xpp3Dom("failOnLeak");
    pluginLevel.setValue("true");
    ((Xpp3Dom) plugin.getConfiguration()).addChild(pluginLevel);
    MavenProject project = project(plugin);
    MavenSession session = session(project);

    assertTrue(Settings.failOnLeakOff(session, project, plugin, off));
    assertFalse(Settings.failOnLeakOff(session, project, plugin, on));
    // Several executions: a single strict one keeps the check strict.
    assertFalse(Settings.failOnLeakOff(session, project, plugin));
  }

  @Test
  void failOnLeakFollowsMavensPrecedenceForAParameter() {
    PluginExecution execution = execution("verify", null);
    Plugin plugin = plugin(execution);
    MavenProject project = project(plugin);
    MavenSession session = session(project);

    assertFalse(Settings.failOnLeakOff(session, project, plugin, execution));
    // Unset in the POM: the project property, then the system property, then the command line.
    project.getProperties().setProperty("glassbox.failOnLeak", "false");
    assertTrue(Settings.failOnLeakOff(session, project, plugin, execution));
    session.getSystemProperties().setProperty("glassbox.failOnLeak", "true");
    assertFalse(Settings.failOnLeakOff(session, project, plugin, execution));
    session.getUserProperties().setProperty("glassbox.failOnLeak", "false");
    assertTrue(Settings.failOnLeakOff(session, project, plugin, execution));
    // Set in the POM, -D does not apply: the plugin-level value, then the execution's.
    ((Xpp3Dom) plugin.getConfiguration()).addChild(configuration("failOnLeak", "true").getChild(0));
    assertFalse(Settings.failOnLeakOff(session, project, plugin, execution));
    execution.setConfiguration(configuration("failOnLeak", "false"));
    assertTrue(Settings.failOnLeakOff(session, project, plugin, execution));
    // No verify execution at all: the plugin level, then the properties.
    assertTrue(Settings.failOnLeakOff(session, project, plugin(), null));
  }

  @Test
  void anExplicitPhaseOnlyWarnsUnderTheConcurrentBuildWithFailOnLeakOffOnTheExecution()
      throws Exception {
    PluginExecution verify = execution("verify", "verify");
    verify.setConfiguration(configuration("failOnLeak", "false"));
    MavenProject project = project(plugin(execution("transform", null), verify));

    maven("4.0.0-rc-7").afterProjectsRead(sessionOf(project, "concurrent", "install"));

    assertEquals("verify", verify.getPhase());
  }

  @Test
  void anExplicitPhaseIsLeftAloneWhereItIsHarmless() throws Exception {
    // after:package is what the rebinding itself uses; none is a deliberate off switch, caught by
    // the binding check.
    maven("4.0.0")
        .afterProjectsRead(
            sessionOf(
                project(plugin(execution("transform", null), execution("verify", "after:package"))),
                "concurrent",
                "install"));
    // No archive can be built by these goals.
    maven("4.0.0")
        .afterProjectsRead(
            sessionOf(
                project(plugin(execution("transform", null), execution("verify", "verify"))),
                "concurrent",
                "test"));
    // The default builder and Maven 3 run the phase verify after package, as before.
    maven("4.0.0")
        .afterProjectsRead(
            sessionOf(
                project(plugin(execution("transform", null), execution("verify", "verify"))),
                "multithreaded",
                "install"));
    maven("3.9.16")
        .afterProjectsRead(
            sessionOf(
                project(plugin(execution("transform", null), execution("verify", "verify"))),
                "concurrent",
                "install"));
  }

  @Test
  void failsafeAtItsDefaultPhasesIsRefusedUnderTheConcurrentBuilder() {
    for (String goal : List.of("verify", "integration-test", "all")) {
      MavenProject project = projectWithFailsafe(null, null);

      MavenExecutionException e =
          assertThrows(
              MavenExecutionException.class,
              () -> maven("4.0.0-rc-7").afterProjectsRead(sessionOf(project, "concurrent", goal)),
              goal);

      assertTrue(e.getMessage().contains("before compilation"), e.getMessage());
      assertTrue(e.getMessage().contains("<phase>after:test</phase>"), e.getMessage());
      assertTrue(e.getMessage().contains("-b concurrent"), e.getMessage());
    }
  }

  @Test
  void failOnLeakDoesNotSoftenTheFailsafeRefusal() {
    MavenProject project = projectWithFailsafe("verify", null);
    ((Xpp3Dom) project.getPlugin("com.macstab.glassbox:glassbox-maven-plugin").getConfiguration())
        .addChild(configuration("failOnLeak", "false").getChild(0));

    assertThrows(
        MavenExecutionException.class,
        () -> maven("4.0.0").afterProjectsRead(sessionOf(project, "concurrent", "verify")));
  }

  @Test
  void failsafeBoundAfterTheTestsIsAcceptedUnderTheConcurrentBuilder() throws Exception {
    for (String phase : List.of("after:test", "after:unit-test", "none")) {
      MavenProject project = projectWithFailsafe(phase, phase);

      maven("4.0.0-rc-7").afterProjectsRead(sessionOf(project, "concurrent", "verify"));
    }
  }

  @Test
  void failsafeBoundAfterPackageIsRefusedBecauseTheTestsAreNotCompiledThere() {
    MavenProject project = projectWithFailsafe("after:package", "after:package");

    MavenExecutionException e =
        assertThrows(
            MavenExecutionException.class,
            () ->
                maven("4.0.0-rc-7").afterProjectsRead(sessionOf(project, "concurrent", "verify")));

    assertTrue(e.getMessage().contains("phase after:package"), e.getMessage());
  }

  @Test
  void aSkippedFailsafeIsNotRefused() throws Exception {
    for (String property :
        List.of("skipITs", "skipTests", "maven.test.skip", "maven.test.skip.exec")) {
      MavenProject project = projectWithFailsafe(null, null);
      MavenSession session = sessionOf(project, "concurrent", "verify");
      session.getUserProperties().setProperty(property, "true");

      maven("4.0.0-rc-7").afterProjectsRead(session);
    }
  }

  @Test
  void aFailsafeSkippedInThePomIsNotRefusedButASkipTheCommandLineOnlySetsIsOverriddenByThePom()
      throws Exception {
    for (String parameter : List.of("skipITs", "skipTests", "skip", "skipExec")) {
      MavenProject project = projectWithFailsafe(null, null);
      project
          .getPlugin("org.apache.maven.plugins:maven-failsafe-plugin")
          .setConfiguration(configuration(parameter, "true"));

      maven("4.0.0-rc-7").afterProjectsRead(sessionOf(project, "concurrent", "verify"));
    }
    // The POM's explicit false wins over -DskipITs=true, as for the mojo parameter.
    MavenProject project = projectWithFailsafe(null, null);
    project
        .getPlugin("org.apache.maven.plugins:maven-failsafe-plugin")
        .setConfiguration(configuration("skipITs", "false"));
    MavenSession session = sessionOf(project, "concurrent", "verify");
    session.getUserProperties().setProperty("skipITs", "true");

    assertThrows(
        MavenExecutionException.class, () -> maven("4.0.0-rc-7").afterProjectsRead(session));
  }

  @Test
  void onlyTheSkippedFailsafeExecutionIsLeftAlone() {
    MavenProject project = projectWithFailsafe(null, null);
    Plugin failsafe = project.getPlugin("org.apache.maven.plugins:maven-failsafe-plugin");
    failsafe.getExecutions().get(0).setConfiguration(configuration("skipITs", "true"));

    // The second execution (verify goal, default phase) still is refused.
    assertThrows(
        MavenExecutionException.class,
        () -> maven("4.0.0-rc-7").afterProjectsRead(sessionOf(project, "concurrent", "verify")));
  }

  @Test
  void aSingleFailsafeGoalAtADefaultPhaseIsRefusedToo() {
    MavenProject project = projectWithFailsafe("after:test", "verify");

    assertThrows(
        MavenExecutionException.class,
        () -> maven("4.0.0").afterProjectsRead(sessionOf(project, "concurrent", "verify")));
  }

  @Test
  void aFailsafeExecutionOfAnotherGoalIsLeftAloneUnderTheConcurrentBuilder() throws Exception {
    MavenProject project = projectWithFailsafe("after:test", "after:test");
    project
        .getPlugin("org.apache.maven.plugins:maven-failsafe-plugin")
        .addExecution(execution("help", null));

    maven("4.0.0").afterProjectsRead(sessionOf(project, "concurrent", "verify"));
  }

  @Test
  void aBlankFailsafePhaseIsNamedAsItsDefaultPhase() {
    MavenProject project = projectWithFailsafe(" ", "after:test");

    MavenExecutionException e =
        assertThrows(
            MavenExecutionException.class,
            () -> maven("4.0.0").afterProjectsRead(sessionOf(project, "concurrent", "verify")));

    assertTrue(e.getMessage().contains("is bound to its default phase."), e.getMessage());
  }

  @Test
  void aBlankVerifyPhaseIsReboundAfterPackageLikeAMissingOne() throws Exception {
    PluginExecution verify = execution("verify", " ");
    MavenProject project = project(plugin(execution("transform", null), verify));

    maven("4.0.0").afterProjectsRead(sessionOf(project, "concurrent", "install"));

    assertEquals(BindingGuard.AFTER_PACKAGE, verify.getPhase());
  }

  @Test
  void aVerifyExecutionInPhaseNoneIsNeitherReboundNorRefusedByTheRebinding() throws Exception {
    PluginExecution off = execution("verify", "none");
    Plugin plugin = plugin(execution("transform", null), off);
    MavenProject project = project(plugin);

    assertFalse(
        BindingGuard.bindVerifyAfterPackage(
            sessionOf(project, "concurrent", "install"), project, plugin, true));

    assertEquals("none", off.getPhase());
    assertEquals(2, plugin.getExecutions().size());
  }

  @Test
  void failsafeIsLeftAloneWhereTheOrderIsRight() throws Exception {
    // Goals that never reach the integration tests.
    maven("4.0.0")
        .afterProjectsRead(sessionOf(projectWithFailsafe(null, null), "concurrent", "test"));
    // The default builder of Maven 4, and Maven 3.
    maven("4.0.0")
        .afterProjectsRead(sessionOf(projectWithFailsafe(null, null), "multithreaded", "verify"));
    maven("3.9.16")
        .afterProjectsRead(sessionOf(projectWithFailsafe(null, null), "concurrent", "verify"));
  }

  /** A project with GlassBox bound fully and Failsafe's two goals in the given phases. */
  private static MavenProject projectWithFailsafe(String integrationTestPhase, String verifyPhase) {
    MavenProject project =
        project(plugin(execution("transform", null), execution("verify", "after:package")));
    Plugin failsafe = new Plugin();
    failsafe.setGroupId("org.apache.maven.plugins");
    failsafe.setArtifactId("maven-failsafe-plugin");
    failsafe.addExecution(execution("integration-test", integrationTestPhase));
    failsafe.addExecution(execution("verify", verifyPhase));
    project.getBuild().addPlugin(failsafe);
    return project;
  }

  private static GlassBoxExtension maven(String version) {
    return new GlassBoxExtension(
        new RuntimeInformation() {
          @Override
          public String getMavenVersion() {
            return version;
          }

          @Override
          public boolean isMavenVersion(String versionRange) {
            throw new UnsupportedOperationException();
          }
        });
  }

  /** A session of the given builder; the goals follow it. */
  static MavenSession sessionOf(MavenProject project, String builder, String goal) {
    MavenSession session = session(project, goal);
    session.getRequest().setBuilderId(builder);
    return session;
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
