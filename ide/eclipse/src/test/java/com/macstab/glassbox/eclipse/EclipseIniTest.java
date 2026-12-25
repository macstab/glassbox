/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The agent line in {@code eclipse.ini}. */
class EclipseIniTest {

  private static final List<String> INI =
      List.of(
          "-startup",
          "plugins/org.eclipse.equinox.launcher_1.7.0.jar",
          "-vmargs",
          "-Xmx2048m",
          "-Dosgi.requiredJavaVersion=21");

  @Test
  void theAgentGoesRightAfterVmargs() {
    assertThat(EclipseIni.withAgent(INI, "/opt/glassbox/glassbox-jdt-agent.jar"))
        .containsExactly(
            "-startup",
            "plugins/org.eclipse.equinox.launcher_1.7.0.jar",
            "-vmargs",
            "-javaagent:/opt/glassbox/glassbox-jdt-agent.jar",
            "-Xmx2048m",
            "-Dosgi.requiredJavaVersion=21");
  }

  @Test
  void withoutVmargsTheyAreAdded() {
    assertThat(
            EclipseIni.withAgent(List.of("-startup", "launcher.jar"), "/a/glassbox-jdt-agent.jar"))
        .containsExactly(
            "-startup", "launcher.jar", "-vmargs", "-javaagent:/a/glassbox-jdt-agent.jar");
  }

  @Test
  void anOlderGlassBoxAgentIsReplacedOtherAgentsStay() {
    List<String> ini =
        List.of(
            "-vmargs",
            "-javaagent:/old/plugins/com.macstab.glassbox.eclipse_0.1.0/lib/glassbox-jdt-agent.jar",
            "-javaagent:/opt/lombok.jar");
    assertThat(EclipseIni.withAgent(ini, "/new/glassbox-jdt-agent.jar"))
        .containsExactly(
            "-vmargs", "-javaagent:/new/glassbox-jdt-agent.jar", "-javaagent:/opt/lombok.jar");
  }

  @Test
  void addingTwiceChangesNothing() {
    List<String> once = EclipseIni.withAgent(INI, "/a/glassbox-jdt-agent.jar");
    assertThat(EclipseIni.withAgent(once, "/a/glassbox-jdt-agent.jar")).isEqualTo(once);
    assertThat(EclipseIni.hasAgent(once, "/a/glassbox-jdt-agent.jar")).isTrue();
    assertThat(EclipseIni.hasAgent(INI, "/a/glassbox-jdt-agent.jar")).isFalse();
  }

  @Test
  void anAgentLineWithBackslashesOrTrailingBlanksNamesTheAgent() {
    List<String> ini = List.of("-vmargs", "-javaagent:C:\\a\\glassbox-jdt-agent.jar  ");
    assertThat(EclipseIni.hasAgent(ini, "C:\\a\\glassbox-jdt-agent.jar")).isTrue();
    assertThat(EclipseIni.hasAgent(ini, "C:/a/glassbox-jdt-agent.jar")).isTrue();
    assertThat(EclipseIni.hasAgent(ini, "C:/b/glassbox-jdt-agent.jar")).isFalse();
  }

  @Test
  void trailingWhitespaceOnVmargsStillCounts() {
    assertThat(
            EclipseIni.withAgent(
                List.of("-startup", "launcher.jar", "-vmargs ", "-Xmx2G"),
                "/a/glassbox-jdt-agent.jar"))
        .containsExactly(
            "-startup",
            "launcher.jar",
            "-vmargs ",
            "-javaagent:/a/glassbox-jdt-agent.jar",
            "-Xmx2G");
  }

  @Test
  void windowsPathsUseForwardSlashes() {
    assertThat(EclipseIni.withAgent(List.of("-vmargs"), "C:\\eclipse\\glassbox-jdt-agent.jar"))
        .containsExactly("-vmargs", "-javaagent:C:/eclipse/glassbox-jdt-agent.jar");
  }
}
