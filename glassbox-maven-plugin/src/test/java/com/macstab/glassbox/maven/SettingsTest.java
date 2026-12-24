/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.Test;

class SettingsTest {

  private final MavenProject project = new MavenProject();
  private final MavenSession session = GlassBoxExtensionTest.session(project);
  private final Plugin plugin = new Plugin();

  @Test
  void anUnsetSettingIsNull() {
    assertNull(Settings.value(session, project, plugin, null, "skip"));
  }

  @Test
  void theCommandLineThenSystemThenProjectPropertiesApplyToAnUnsetParameter() {
    project.getProperties().setProperty("glassbox.skip", "project");
    assertEquals("project", Settings.value(session, project, plugin, null, "skip"));
    session.getSystemProperties().setProperty("glassbox.skip", "system");
    assertEquals("system", Settings.value(session, project, plugin, null, "skip"));
    session.getUserProperties().setProperty("glassbox.skip", "user");
    assertEquals("user", Settings.value(session, project, plugin, null, "skip"));
  }

  @Test
  void aBlankPomValueCountsAsUnsetAndAnUnresolvedExpressionStandsForTheDefault() {
    session.getUserProperties().setProperty("glassbox.skip", "true");
    plugin.setConfiguration(configuration("skip", " "));
    assertEquals("true", Settings.value(session, project, plugin, null, "skip"));
    // Maven finds no value for the expression and gives the mojo the parameter's default.
    plugin.setConfiguration(configuration("skip", "${undefined}"));
    assertNull(Settings.value(session, project, plugin, null, "skip"));
    PluginExecution execution = new PluginExecution();
    execution.setConfiguration(configuration("skip", "${undefined}"));
    plugin.setConfiguration(configuration("skip", "true"));
    assertNull(Settings.value(session, project, plugin, execution, "skip"));
  }

  @Test
  void aPomValueBeatsEveryPropertyAndTheExecutionBeatsThePluginLevel() {
    session.getUserProperties().setProperty("glassbox.failOnLeak", "true");
    plugin.setConfiguration(configuration("failOnLeak", "false"));
    PluginExecution execution = new PluginExecution();
    assertEquals("false", Settings.value(session, project, plugin, execution, "failOnLeak"));

    execution.setConfiguration(configuration("failOnLeak", "true"));
    plugin.setConfiguration(configuration("failOnLeak", "false"));
    assertEquals("true", Settings.value(session, project, plugin, execution, "failOnLeak"));
  }

  @Test
  void oneVerifyExecutionWithFailOnLeakOffTurnsSomeLeakCheckOff() {
    assertFalse(Settings.failOnLeakOffAnywhere(session, project, plugin));
    plugin.setConfiguration(configuration("failOnLeak", "false"));
    assertTrue(Settings.failOnLeakOffAnywhere(session, project, plugin));

    plugin.setConfiguration(null);
    PluginExecution off = new PluginExecution();
    off.setGoals(java.util.List.of("verify"));
    off.setConfiguration(configuration("failOnLeak", "false"));
    PluginExecution on = new PluginExecution();
    on.setGoals(java.util.List.of("verify"));
    PluginExecution other = new PluginExecution();
    other.setGoals(java.util.List.of("transform"));
    plugin.addExecution(other);
    plugin.addExecution(on);
    assertFalse(Settings.failOnLeakOffAnywhere(session, project, plugin));
    plugin.addExecution(off);
    assertTrue(Settings.failOnLeakOffAnywhere(session, project, plugin));
    assertFalse(Settings.failOnLeakOff(session, project, plugin));
  }

  @Test
  void skipFollowsThePomBeforeTheCommandLine() {
    session.getUserProperties().setProperty("glassbox.skip", "true");
    assertTrue(Settings.skip(session, project, plugin));

    plugin.setConfiguration(configuration("skip", "false"));
    assertFalse(Settings.skip(session, project, plugin));
  }

  @Test
  void javacPluginIsOnUnlessSwitchedOff() {
    assertTrue(Settings.javacPlugin(session, project, plugin));

    session.getUserProperties().setProperty("glassbox.javacPlugin", "FALSE");
    assertFalse(Settings.javacPlugin(session, project, plugin));

    plugin.setConfiguration(configuration("javacPlugin", "true"));
    assertTrue(Settings.javacPlugin(session, project, plugin));
  }

  @Test
  void allowGlassBoxInMainFollowsThePomBeforeTheCommandLine() {
    session.getUserProperties().setProperty("glassbox.allowGlassBoxInMain", "true");
    assertTrue(Settings.allowGlassBoxInMain(session, project, plugin, null));

    plugin.setConfiguration(configuration("allowGlassBoxInMain", "false"));
    assertFalse(Settings.allowGlassBoxInMain(session, project, plugin, null));
  }

  @Test
  void theEnvironmentVariableAppliesOnlyWhenNothingElseSetsAllowGlassBoxInMain() {
    assertFalse(Settings.allowGlassBoxInMain(session, project, plugin, null));
    assertFalse(Settings.allowGlassBoxInMain(session, project, plugin, "false"));
    assertTrue(Settings.allowGlassBoxInMain(session, project, plugin, " TRUE "));

    session.getUserProperties().setProperty("glassbox.allowGlassBoxInMain", "false");
    assertFalse(Settings.allowGlassBoxInMain(session, project, plugin, "true"));

    session.getUserProperties().clear();
    plugin.setConfiguration(configuration("allowGlassBoxInMain", "false"));
    assertFalse(Settings.allowGlassBoxInMain(session, project, plugin, "true"));

    plugin.setConfiguration(configuration("allowGlassBoxInMain", "true"));
    assertTrue(Settings.allowGlassBoxInMain(session, project, plugin, "false"));
  }

  @Test
  void anExplicitMojoParameterBeatsTheEnvironmentVariable() {
    assertFalse(Settings.allowGlassBoxInMain(Boolean.FALSE, "true"));
    assertTrue(Settings.allowGlassBoxInMain(Boolean.TRUE, "false"));
    assertTrue(Settings.allowGlassBoxInMain(null, "true"));
    assertFalse(Settings.allowGlassBoxInMain(null, null));
  }

  @Test
  void untilIsRequiredWhenRequiredAttributesListItAtPluginLevelOrInAnExecution() {
    assertFalse(Settings.requiresUntil(plugin));

    plugin.setConfiguration(requiredAttributes("value"));
    assertFalse(Settings.requiresUntil(plugin));

    plugin.setConfiguration(requiredAttributes("value", " until "));
    assertTrue(Settings.requiresUntil(plugin));

    plugin.setConfiguration(null);
    PluginExecution execution = new PluginExecution();
    execution.setConfiguration(requiredAttributes("until"));
    plugin.addExecution(execution);
    assertTrue(Settings.requiresUntil(plugin));
  }

  @Test
  void anEmptyListElementRequiresNothing() {
    plugin.setConfiguration(requiredAttributes((String) null));
    assertFalse(Settings.requiresUntil(plugin));

    plugin.setConfiguration(requiredAttributes(null, "until"));
    assertTrue(Settings.requiresUntil(plugin));
  }

  @Test
  void untilIsRequiredInTheCommaSeparatedForm() {
    plugin.setConfiguration(configuration("requiredAttributes", "value, until"));
    assertTrue(Settings.requiresUntil(plugin));

    plugin.setConfiguration(configuration("requiredAttributes", "value,until"));
    assertTrue(Settings.requiresUntil(plugin));

    plugin.setConfiguration(configuration("requiredAttributes", "value,untilX"));
    assertFalse(Settings.requiresUntil(plugin));
  }

  @Test
  void booleanSettingsFollowMavensConversionSoNoIsFalse() {
    // Maven reads "true" in any case as true and everything else as false.
    session.getUserProperties().setProperty("glassbox.javacPlugin", "no");
    assertFalse(Settings.javacPlugin(session, project, plugin));

    session.getUserProperties().setProperty("glassbox.failOnLeak", "no");
    assertTrue(Settings.failOnLeakOff(session, project, plugin));

    session.getUserProperties().setProperty("glassbox.failOnLeak", "TRUE");
    assertFalse(Settings.failOnLeakOff(session, project, plugin));
  }

  private static Xpp3Dom requiredAttributes(String... items) {
    Xpp3Dom configuration = new Xpp3Dom("configuration");
    Xpp3Dom list = new Xpp3Dom("requiredAttributes");
    for (String item : items) {
      Xpp3Dom child = new Xpp3Dom("requiredAttribute");
      child.setValue(item);
      list.addChild(child);
    }
    configuration.addChild(list);
    return configuration;
  }

  private static Xpp3Dom configuration(String name, String value) {
    Xpp3Dom configuration = new Xpp3Dom("configuration");
    Xpp3Dom child = new Xpp3Dom(name);
    child.setValue(value);
    configuration.addChild(child);
    return configuration;
  }
}
