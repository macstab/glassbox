/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AgentCheckTest {

  @TempDir Path dir;

  @Test
  void prefersTheInstallationConfWhenItIsWritable() throws IOException {
    Path install = Files.createDirectories(dir.resolve("install/etc"));
    Files.writeString(install.resolve("netbeans.conf"), "netbeans_default_options=\"\"");
    Path userDir = Files.createDirectories(dir.resolve("user/etc"));
    Files.writeString(userDir.resolve("netbeans.conf"), "netbeans_default_options=\"\"");
    System.setProperty("netbeans.home", dir.resolve("install/bin").toString());
    System.setProperty("netbeans.user", dir.resolve("user").toString());

    try {
      assertThat(AgentCheck.writableConfFile())
          .isEqualTo(install.resolve("netbeans.conf").toFile());
    } finally {
      System.clearProperty("netbeans.home");
      System.clearProperty("netbeans.user");
    }
  }

  @Test
  void fallsBackToTheUserConfWhenTheInstallationHasNone() throws IOException {
    Path userDir = Files.createDirectories(dir.resolve("user/etc"));
    Files.writeString(userDir.resolve("netbeans.conf"), "netbeans_default_options=\"\"");
    System.setProperty("netbeans.home", dir.resolve("no-such-install/bin").toString());
    System.setProperty("netbeans.user", dir.resolve("user").toString());

    try {
      assertThat(AgentCheck.writableConfFile())
          .isEqualTo(userDir.resolve("netbeans.conf").toFile());
    } finally {
      System.clearProperty("netbeans.home");
      System.clearProperty("netbeans.user");
    }
  }

  @Test
  void isNullWhenNeitherFileExists() {
    System.setProperty("netbeans.home", dir.resolve("no-such-install/bin").toString());
    System.setProperty("netbeans.user", dir.resolve("no-such-user").toString());

    try {
      assertThat(AgentCheck.writableConfFile()).isNull();
    } finally {
      System.clearProperty("netbeans.home");
      System.clearProperty("netbeans.user");
    }
  }

  @Test
  void copiesTheAgentJarToAStableLocationNamedByItsContent() throws IOException {
    Path source = agent("the agent jar content");
    Path home = Files.createDirectory(dir.resolve("home"));

    File stable = AgentCheck.stableAgentJar(source.toFile(), home.toFile());

    assertThat(stable.getParentFile()).isEqualTo(home.resolve(".glassbox/agents").toFile());
    assertThat(stable.getName()).matches("glassbox-javac-agent-[0-9a-f]{12}\\.jar");
    assertThat(Files.readString(stable.toPath())).isEqualTo("the agent jar content");
  }

  @Test
  void reusesTheStableCopyOfTheSameAgent() throws IOException {
    Path source = agent("the agent jar content");
    Path home = Files.createDirectory(dir.resolve("home"));
    File first = AgentCheck.stableAgentJar(source.toFile(), home.toFile());
    java.nio.file.attribute.FileTime before = Files.getLastModifiedTime(first.toPath());

    File second = AgentCheck.stableAgentJar(source.toFile(), home.toFile());

    assertThat(second).isEqualTo(first);
    assertThat(Files.getLastModifiedTime(second.toPath())).isEqualTo(before);
  }

  @Test
  void anUpdatedAgentGetsItsOwnCopyAndLeavesTheLoadedOneAlone() throws IOException {
    Path home = Files.createDirectory(dir.resolve("home"));
    File old = AgentCheck.stableAgentJar(agent("the old agent").toFile(), home.toFile());

    File updated = AgentCheck.stableAgentJar(agent("the new agent").toFile(), home.toFile());

    assertThat(updated).isNotEqualTo(old);
    assertThat(Files.readString(old.toPath())).isEqualTo("the old agent");
    assertThat(Files.readString(updated.toPath())).isEqualTo("the new agent");
  }

  @Test
  void aMissingAgentCanBeDeclinedAnOutdatedOneCannot() {
    AgentCheck.Offer missing = AgentCheck.offer(false);
    AgentCheck.Offer outdated = AgentCheck.offer(true);

    assertThat(missing.title()).isEqualTo("GlassBox: the javac agent is not active");
    assertThat(missing.button()).isEqualTo("Add");
    assertThat(missing.canDecline()).isTrue();
    assertThat(outdated.title()).isEqualTo("GlassBox: the javac agent is older than the module");
    assertThat(outdated.button()).isEqualTo("Update");
    assertThat(outdated.canDecline()).isFalse();
    assertThat(outdated.text()).contains("older version").contains("Update it");
  }

  @Test
  void theAgentGoesIntoTheConfFromAStableCopy() throws IOException {
    Path conf = dir.resolve("netbeans.conf");
    Files.writeString(conf, "netbeans_default_options=\"-J-Xmx1g\"\n");
    Path home = Files.createDirectory(dir.resolve("home"));

    AgentCheck.applyAndDescribe(
        conf.toFile(), agent("the agent jar content").toFile(), home.toFile());

    assertThat(Files.readString(conf))
        .contains("-J-javaagent:")
        .contains(home.resolve(".glassbox").resolve("agents").toString());
  }

  @Test
  void withoutAnEditableConfTheUserIsToldToAddTheStableCopyNotTheModulesJar() throws IOException {
    Path home = Files.createDirectory(dir.resolve("home"));
    File agent = agent("the agent jar content").toFile();

    AgentCheck.Notice notice = AgentCheck.applyAndDescribe(null, agent, home.toFile());

    File copy = AgentCheck.stableAgentJar(agent, home.toFile());
    assertThat(copy).isFile();
    assertThat(notice.text())
        .contains("-J-javaagent:" + copy.getAbsolutePath())
        .doesNotContain(agent.getAbsolutePath());
  }

  @Test
  void theUserIsToldToRestartAfterTheConfWasUpdated() throws IOException {
    Path conf = dir.resolve("netbeans.conf");
    Files.writeString(conf, "netbeans_default_options=\"\"\n");
    Path home = Files.createDirectory(dir.resolve("home"));

    AgentCheck.Notice notice =
        AgentCheck.applyAndDescribe(conf.toFile(), agent("agent").toFile(), home.toFile());

    assertThat(notice.title()).isEqualTo("GlassBox: restart to activate the javac agent");
    assertThat(notice.text()).startsWith(conf.toFile().getAbsolutePath());
  }

  @Test
  void theUserIsToldWhatToAddWhenTheConfCannotTakeIt() throws IOException {
    Path conf = dir.resolve("netbeans.conf");
    Files.writeString(conf, "netbeans_jdkhome=\"/jdk\"\n");
    Path home = Files.createDirectory(dir.resolve("home"));
    File agent = agent("agent").toFile();

    AgentCheck.Notice notice = AgentCheck.applyAndDescribe(conf.toFile(), agent, home.toFile());

    assertThat(notice.title()).isEqualTo("GlassBox: could not update netbeans.conf");
    assertThat(notice.text())
        .contains(
            "-J-javaagent:" + AgentCheck.stableAgentJar(agent, home.toFile()).getAbsolutePath())
        .contains("netbeans_default_options yourself");
  }

  @Test
  void aConfThatCannotBeReadIsReportedWithItsReason() throws IOException {
    Path home = Files.createDirectory(dir.resolve("home"));

    AgentCheck.Notice notice =
        AgentCheck.applyAndDescribe(
            dir.resolve("gone/netbeans.conf").toFile(), agent("agent").toFile(), home.toFile());

    assertThat(notice.title()).isEqualTo("GlassBox: could not update netbeans.conf");
    assertThat(notice.text()).contains("netbeans.conf");
  }

  @Test
  void netbeansConfIsReplacedAsAWhole() throws IOException {
    Path conf = dir.resolve("netbeans.conf");
    Files.writeString(conf, "netbeans_default_options=\"-J-Xmx1g\"\n");

    AgentCheck.writeAtomically(conf, "netbeans_default_options=\"-J-Xmx2g\"\n");

    assertThat(Files.readString(conf)).isEqualTo("netbeans_default_options=\"-J-Xmx2g\"\n");
    try (var siblings = Files.list(dir)) {
      assertThat(siblings).containsExactly(conf);
    }
  }

  @Test
  void aConfWithoutDefaultOptionsIsLeftAloneAndReported() throws IOException {
    // The netbeans.conf of a user directory usually has no netbeans_default_options line.
    Path conf = dir.resolve("netbeans.conf");
    Files.writeString(conf, "# user overrides\nnetbeans_jdkhome=\"/jdk\"\n");

    boolean added = AgentCheck.addToConf(conf.toFile(), new File("/a/glassbox-javac-agent-1.jar"));

    assertThat(added).isFalse();
    assertThat(Files.readString(conf)).isEqualTo("# user overrides\nnetbeans_jdkhome=\"/jdk\"\n");
  }

  @Test
  void theAgentOfAnUpdatedModuleReplacesTheOlderOneInTheConf() throws IOException {
    Path conf = dir.resolve("netbeans.conf");
    Files.writeString(
        conf,
        "netbeans_default_options=\"-J-Xmx2g -J-javaagent:/h/.glassbox/agents/glassbox-javac-agent-aaaaaaaaaaaa.jar\"\n");

    // The conf takes the path as the platform writes it (D:\\h\\... on Windows).
    File updated = new File("/h/.glassbox/agents/glassbox-javac-agent-bbbbbbbbbbbb.jar");
    boolean added = AgentCheck.addToConf(conf.toFile(), updated);

    assertThat(added).isTrue();
    assertThat(Files.readString(conf))
        .isEqualTo(
            "netbeans_default_options=\"-J-Xmx2g -J-javaagent:"
                + updated.getAbsolutePath()
                + "\"\n");
  }

  private Path agent(String content) throws IOException {
    Path moduleExt = Files.createDirectories(dir.resolve("install/modules/ext"));
    Path source = moduleExt.resolve("glassbox-javac-agent.jar");
    Files.writeString(source, content);
    return source;
  }
}
