/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class AgentCheckTest {

  @TempDir Path dir;

  @Test
  void listsTheConfsInTheOrderTheLauncherReadsThem() throws IOException {
    Path install = Files.createDirectories(dir.resolve("install/etc"));
    Files.writeString(install.resolve("netbeans.conf"), "netbeans_default_options=\"\"");
    Path userDir = Files.createDirectories(dir.resolve("user/etc"));
    Files.writeString(userDir.resolve("netbeans.conf"), "netbeans_default_options=\"\"");
    System.setProperty("netbeans.home", dir.resolve("install/bin").toString());
    System.setProperty("netbeans.user", dir.resolve("user").toString());

    try {
      assertThat(AgentCheck.confFiles())
          .containsExactly(
              install.resolve("netbeans.conf").toFile(), userDir.resolve("netbeans.conf").toFile());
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
      assertThat(AgentCheck.confFiles()).containsExactly(userDir.resolve("netbeans.conf").toFile());
    } finally {
      System.clearProperty("netbeans.home");
      System.clearProperty("netbeans.user");
    }
  }

  @Test
  void isEmptyWhenNeitherFileExists() {
    System.setProperty("netbeans.home", dir.resolve("no-such-install/bin").toString());
    System.setProperty("netbeans.user", dir.resolve("no-such-user").toString());

    try {
      assertThat(AgentCheck.confFiles()).isEmpty();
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
        List.of(conf.toFile()), agent("the agent jar content").toFile(), home.toFile());

    assertThat(Files.readString(conf))
        .contains("-J-javaagent:")
        .contains(home.resolve(".glassbox").resolve("agents").toString());
  }

  @Test
  void withoutAnEditableConfTheUserIsToldToAddTheStableCopyNotTheModulesJar() throws IOException {
    Path home = Files.createDirectory(dir.resolve("home"));
    File agent = agent("the agent jar content").toFile();

    AgentCheck.Notice notice = AgentCheck.applyAndDescribe(List.of(), agent, home.toFile());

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
        AgentCheck.applyAndDescribe(List.of(conf.toFile()), agent("agent").toFile(), home.toFile());

    assertThat(notice.title()).isEqualTo("GlassBox: restart to activate the javac agent");
    assertThat(notice.text()).startsWith(conf.toFile().getAbsolutePath());
  }

  @Test
  void theUserIsToldWhatToAddWhenTheConfCannotTakeIt() throws IOException {
    Path conf = dir.resolve("netbeans.conf");
    Files.writeString(conf, "netbeans_jdkhome=\"/jdk\"\n");
    Path home = Files.createDirectory(dir.resolve("home"));
    File agent = agent("agent").toFile();

    AgentCheck.Notice notice =
        AgentCheck.applyAndDescribe(List.of(conf.toFile()), agent, home.toFile());

    assertThat(notice.title()).isEqualTo("GlassBox: could not update netbeans.conf");
    assertThat(notice.text())
        .contains(
            "-J-javaagent:" + AgentCheck.stableAgentJar(agent, home.toFile()).getAbsolutePath())
        .contains("netbeans_default_options yourself");
  }

  @Test
  void theLineToAddByHandQuotesAPathWithSpaces() throws IOException {
    // NetBeans splits the options on spaces: C:\Users\John Doe needs the quoted form.
    Path home = Files.createDirectory(dir.resolve("John Doe"));
    File agent = agent("agent").toFile();

    AgentCheck.Notice notice = AgentCheck.applyAndDescribe(List.of(), agent, home.toFile());

    assertThat(notice.text())
        .contains(
            "Add -J-javaagent:\\\""
                + AgentCheck.stableAgentJar(agent, home.toFile()).getAbsolutePath()
                + "\\\" to netbeans_default_options yourself");
  }

  @Test
  void aConfThatCannotBeReadIsReportedWithItsReason() throws IOException {
    Path home = Files.createDirectory(dir.resolve("home"));

    AgentCheck.Notice notice =
        AgentCheck.applyAndDescribe(
            List.of(dir.resolve("gone/netbeans.conf").toFile()),
            agent("agent").toFile(),
            home.toFile());

    assertThat(notice.title()).isEqualTo("GlassBox: could not update netbeans.conf");
    assertThat(notice.text()).contains("netbeans.conf");
  }

  /**
   * A conf that is writable itself, in a directory that is not: what an ACL or a mode makes of it.
   */
  private Path confInReadOnlyDirectory(String name) throws IOException {
    Path etc = Files.createDirectory(dir.resolve(name));
    Path conf = Files.writeString(etc.resolve("netbeans.conf"), "netbeans_default_options=\"\"\n");
    assertThat(etc.toFile().setWritable(false)).isTrue();
    // root writes into a read-only folder anyway.
    assumeThat(Files.isWritable(etc)).as("the directory is read-only for this user").isFalse();
    return conf;
  }

  @Test
  @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Windows cannot make a folder read-only")
  void aConfThatCannotBeReplacedStillTellsTheUserWhichLineToAdd() throws IOException {
    Path conf = confInReadOnlyDirectory("locked");
    Path home = Files.createDirectory(dir.resolve("home"));
    File agent = agent("agent").toFile();

    AgentCheck.Notice notice =
        AgentCheck.applyAndDescribe(List.of(conf.toFile()), agent, home.toFile());

    assertThat(notice.title()).isEqualTo("GlassBox: could not update netbeans.conf");
    assertThat(notice.text())
        .contains(
            "-J-javaagent:" + AgentCheck.stableAgentJar(agent, home.toFile()).getAbsolutePath());
  }

  /**
   * The launcher reads the installation's conf and then the user directory's: an options line there
   * replaces the installation's, so the agent belongs in the user directory's.
   */
  @Test
  void theAgentGoesIntoTheConfTheLauncherReadsLast() throws IOException {
    Path installConf = Files.createDirectories(dir.resolve("install/etc")).resolve("netbeans.conf");
    Files.writeString(installConf, "netbeans_default_options=\"-J-Xss2m\"\n");
    Path userConf = Files.createDirectories(dir.resolve("user/etc")).resolve("netbeans.conf");
    Files.writeString(userConf, "netbeans_default_options=\"-J-Xss2m -J-Xmx4g\"\n");
    Path home = Files.createDirectory(dir.resolve("home"));

    AgentCheck.Notice notice =
        AgentCheck.applyAndDescribe(
            List.of(installConf.toFile(), userConf.toFile()),
            agent("agent").toFile(),
            home.toFile());

    assertThat(notice.title()).isEqualTo("GlassBox: restart to activate the javac agent");
    assertThat(notice.text()).startsWith(userConf.toFile().getAbsolutePath());
    assertThat(Files.readString(userConf)).contains("-J-javaagent:");
    assertThat(Files.readString(installConf)).isEqualTo("netbeans_default_options=\"-J-Xss2m\"\n");
  }

  @Test
  void aUserConfWithASingleQuotedOptionsLineGetsTheAgent() throws IOException {
    Path installConf = Files.createDirectories(dir.resolve("install/etc")).resolve("netbeans.conf");
    Files.writeString(installConf, "netbeans_default_options=\"-J-Xss2m\"\n");
    Path userConf = Files.createDirectories(dir.resolve("user/etc")).resolve("netbeans.conf");
    Files.writeString(userConf, "netbeans_default_options='-J-Xmx4g'\n");
    Path home = Files.createDirectory(dir.resolve("home"));

    AgentCheck.Notice notice =
        AgentCheck.applyAndDescribe(
            List.of(installConf.toFile(), userConf.toFile()),
            agent("agent").toFile(),
            home.toFile());

    assertThat(notice.text()).startsWith(userConf.toFile().getAbsolutePath());
    assertThat(Files.readString(userConf))
        .startsWith("netbeans_default_options='-J-Xmx4g -J-javaagent:");
    assertThat(Files.readString(installConf)).isEqualTo("netbeans_default_options=\"-J-Xss2m\"\n");
  }

  @Test
  void aUserConfLineThatCannotBeEditedSafelyIsNotSkippedForTheInstallationsConf()
      throws IOException {
    Path installConf = Files.createDirectories(dir.resolve("install/etc")).resolve("netbeans.conf");
    Files.writeString(installConf, "netbeans_default_options=\"-J-Xss2m\"\n");
    Path userConf = Files.createDirectories(dir.resolve("user/etc")).resolve("netbeans.conf");
    Files.writeString(userConf, "netbeans_default_options=$OTHER_OPTIONS\n");
    Path home = Files.createDirectory(dir.resolve("home"));
    File agent = agent("agent").toFile();

    AgentCheck.Notice notice =
        AgentCheck.applyAndDescribe(
            List.of(installConf.toFile(), userConf.toFile()), agent, home.toFile());

    assertThat(notice.title()).isEqualTo("GlassBox: could not update netbeans.conf");
    assertThat(notice.text())
        .contains(
            "-J-javaagent:" + AgentCheck.stableAgentJar(agent, home.toFile()).getAbsolutePath())
        .contains("netbeans_default_options yourself");
    assertThat(Files.readString(installConf)).isEqualTo("netbeans_default_options=\"-J-Xss2m\"\n");
    assertThat(Files.readString(userConf)).isEqualTo("netbeans_default_options=$OTHER_OPTIONS\n");
  }

  @Test
  void aUserConfWithoutAnOptionsLineLeavesTheAgentToTheInstallationsConf() throws IOException {
    Path installConf = Files.createDirectories(dir.resolve("install/etc")).resolve("netbeans.conf");
    Files.writeString(installConf, "netbeans_default_options=\"-J-Xss2m\"\n");
    Path userConf = Files.createDirectories(dir.resolve("user/etc")).resolve("netbeans.conf");
    Files.writeString(userConf, "netbeans_jdkhome=\"/jdk\"\n");
    Path home = Files.createDirectory(dir.resolve("home"));

    AgentCheck.Notice notice =
        AgentCheck.applyAndDescribe(
            List.of(installConf.toFile(), userConf.toFile()),
            agent("agent").toFile(),
            home.toFile());

    assertThat(notice.text()).startsWith(installConf.toFile().getAbsolutePath());
    assertThat(Files.readString(installConf)).contains("-J-javaagent:");
    assertThat(Files.readString(userConf)).isEqualTo("netbeans_jdkhome=\"/jdk\"\n");
  }

  /**
   * The installation's line is replaced by the user directory's, so the agent there never starts.
   */
  @Test
  @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Windows cannot make a folder read-only")
  void aUserConfThatCannotBeReplacedDoesNotFallBackToTheInstallationsConf() throws IOException {
    Path userConf = confInReadOnlyDirectory("locked");
    Path installConf = Files.createDirectories(dir.resolve("install/etc")).resolve("netbeans.conf");
    Files.writeString(installConf, "netbeans_default_options=\"\"\n");
    Path home = Files.createDirectory(dir.resolve("home"));

    AgentCheck.Notice notice =
        AgentCheck.applyAndDescribe(
            List.of(installConf.toFile(), userConf.toFile()),
            agent("agent").toFile(),
            home.toFile());

    assertThat(notice.title()).isEqualTo("GlassBox: could not update netbeans.conf");
    assertThat(notice.text()).contains("netbeans_default_options yourself (");
    assertThat(Files.readString(installConf)).isEqualTo("netbeans_default_options=\"\"\n");
  }

  @AfterEach
  void makeDirectoriesWritableAgain() {
    File[] children = dir.toFile().listFiles();
    if (children != null) {
      for (File child : children) {
        child.setWritable(true);
      }
    }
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
  void theRewrittenConfKeepsItsPermissions() throws IOException {
    // The launcher of every other user of a shared installation sources this file.
    Path conf = dir.resolve("netbeans.conf");
    Files.writeString(conf, "netbeans_default_options=\"-J-Xss2m\"\n");
    assumeThat(Files.getFileAttributeView(conf, PosixFileAttributeView.class)).isNotNull();
    Files.setPosixFilePermissions(conf, PosixFilePermissions.fromString("rw-r--r--"));

    assertThat(AgentCheck.addToConf(conf.toFile(), new File("/a/glassbox-javac-agent-1.jar")))
        .isTrue();

    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(conf)))
        .isEqualTo("rw-r--r--");
  }

  @Test
  void aFileSystemWithoutPosixPermissionsHasNoneToCopy() throws IOException {
    try (FileSystem zip =
        FileSystems.newFileSystem(dir.resolve("conf.zip"), Map.of("create", "true"))) {
      Path conf = Files.writeString(zip.getPath("netbeans.conf"), "old");
      Path tmp = Files.writeString(zip.getPath("netbeans.conf.tmp"), "new");
      assertThat(Files.getFileAttributeView(conf, PosixFileAttributeView.class)).isNull();

      AgentCheck.copyPermissions(conf, tmp);

      assertThat(Files.readString(tmp)).isEqualTo("new");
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
