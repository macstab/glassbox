/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Copying the agent to a stable location and rewriting {@code eclipse.ini}. */
class AgentSetupTest {

  @Test
  void theRunningAgentIsTheValueOfItsMarkerProperty() {
    String key = "com.macstab.glassbox.jdt.hooks";
    Object before = System.getProperties().get(key);
    try {
      System.getProperties().remove(key);
      assertThat(AgentSetup.runningAgent()).isNull();
      assertThat(AgentSetup.agentRuns()).isFalse();

      System.setProperty(key, "2.0.0");
      assertThat(AgentSetup.runningAgent()).isEqualTo("2.0.0");
      assertThat(AgentSetup.agentRuns()).isTrue();
    } finally {
      if (before == null) {
        System.getProperties().remove(key);
      } else {
        System.getProperties().put(key, before);
      }
    }
  }

  @Test
  void installReplacesTheOlderAgentOfAnUpdatedPlugin(@TempDir Path tmp) throws Exception {
    Path ini = tmp.resolve("eclipse.ini");
    Files.writeString(
        ini, "-vmargs\n-javaagent:/h/.glassbox/agents/glassbox-jdt-agent-1.1.0.jar\n-Xmx2G\n");

    assertThat(AgentSetup.install(ini, Path.of("/h/.glassbox/agents/glassbox-jdt-agent-2.0.0.jar")))
        .isTrue();

    assertThat(Files.readString(ini))
        .isEqualTo(
            "-vmargs\n-javaagent:/h/.glassbox/agents/glassbox-jdt-agent-2.0.0.jar\n-Xmx2G\n");
  }

  @Test
  void copiesTheAgentUnderTheHomeDirectory(@TempDir Path tmp) throws Exception {
    Path home = tmp.resolve("home");
    Path bundled = Files.writeString(tmp.resolve("glassbox-jdt-agent.jar"), "agent bytes");

    Path target = AgentSetup.stableAgentPath(home, bundled, "glassbox-jdt-agent-1.2.3.jar");

    assertThat(target).isEqualTo(home.resolve(".glassbox/agents/glassbox-jdt-agent-1.2.3.jar"));
    assertThat(Files.readString(target)).isEqualTo("agent bytes");
  }

  @Test
  void reusesAnIdenticalCopyWithoutRewritingIt(@TempDir Path tmp) throws Exception {
    Path home = tmp.resolve("home");
    Path bundled = Files.writeString(tmp.resolve("glassbox-jdt-agent.jar"), "agent bytes");
    Path first = AgentSetup.stableAgentPath(home, bundled, "glassbox-jdt-agent-1.2.3.jar");
    long before = Files.getLastModifiedTime(first).toMillis();
    Thread.sleep(5);

    Path second = AgentSetup.stableAgentPath(home, bundled, "glassbox-jdt-agent-1.2.3.jar");

    assertThat(second).isEqualTo(first);
    assertThat(Files.getLastModifiedTime(second).toMillis()).isEqualTo(before);
  }

  @Test
  void replacesAStaleCopyOfTheSameName(@TempDir Path tmp) throws Exception {
    Path home = tmp.resolve("home");
    Path target = home.resolve(".glassbox/agents/glassbox-jdt-agent-1.2.3.jar");
    Files.createDirectories(target.getParent());
    Files.writeString(target, "stale bytes");
    Path bundled = Files.writeString(tmp.resolve("glassbox-jdt-agent.jar"), "agent bytes");

    Path copied = AgentSetup.stableAgentPath(home, bundled, "glassbox-jdt-agent-1.2.3.jar");

    assertThat(Files.readString(copied)).isEqualTo("agent bytes");
  }

  @Test
  void installRewritesEclipseIniKeepingItsLineSeparator(@TempDir Path tmp) throws Exception {
    Path ini = tmp.resolve("eclipse.ini");
    Files.writeString(ini, "-startup\r\nlauncher.jar\r\n-vmargs\r\n-Xmx2G\r\n");

    assertThat(AgentSetup.install(ini, Path.of("/opt/glassbox/glassbox-jdt-agent.jar"))).isTrue();

    assertThat(Files.readString(ini))
        .isEqualTo(
            "-startup\r\nlauncher.jar\r\n-vmargs\r\n-javaagent:/opt/glassbox/glassbox-jdt-agent.jar\r\n-Xmx2G\r\n");
  }

  @Test
  void installWithoutATrailingNewlineAddsNone(@TempDir Path tmp) throws Exception {
    Path ini = tmp.resolve("eclipse.ini");
    Files.writeString(ini, "-startup\nlauncher.jar\n-vmargs\n-Xmx2G");

    assertThat(AgentSetup.install(ini, Path.of("/a/glassbox-jdt-agent.jar"))).isTrue();

    assertThat(Files.readString(ini))
        .isEqualTo("-startup\nlauncher.jar\n-vmargs\n-javaagent:/a/glassbox-jdt-agent.jar\n-Xmx2G");
  }
}
