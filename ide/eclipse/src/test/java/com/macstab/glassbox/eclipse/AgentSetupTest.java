/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.AgentJars;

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

  @Test
  void installKeepsThePermissionsOfTheIni(@TempDir Path tmp) throws Exception {
    // The launcher of every other user of a shared installation reads this file.
    Path ini = Files.writeString(tmp.resolve("eclipse.ini"), "-vmargs\n-Xmx2G\n");
    assumeThat(Files.getFileAttributeView(ini, PosixFileAttributeView.class)).isNotNull();
    Files.setPosixFilePermissions(ini, PosixFilePermissions.fromString("rw-rw-r--"));

    assertThat(AgentSetup.install(ini, Path.of("/a/glassbox-jdt-agent.jar"))).isTrue();

    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(ini)))
        .isEqualTo("rw-rw-r--");
  }

  @Test
  void aFileSystemWithoutPosixPermissionsHasNoneToCopy(@TempDir Path tmp) throws Exception {
    try (FileSystem zip =
        FileSystems.newFileSystem(tmp.resolve("ini.zip"), Map.of("create", "true"))) {
      Path ini = Files.writeString(zip.getPath("eclipse.ini"), "old");
      Path temp = Files.writeString(zip.getPath("eclipse.ini.tmp"), "new");
      assertThat(Files.getFileAttributeView(ini, PosixFileAttributeView.class)).isNull();

      AgentSetup.copyPermissions(ini, temp);

      assertThat(Files.readString(temp)).isEqualTo("new");
    }
  }

  @Test
  void theIniFileIsNamedAfterTheLauncherWithTheFallbackLast() {
    assertThat(AgentSetup.iniCandidates(Path.of("/opt/sts/SpringToolSuite4")))
        .containsExactly(
            Path.of("/opt/sts/SpringToolSuite4.ini"),
            Path.of("/opt/sts/../Eclipse/SpringToolSuite4.ini"),
            Path.of("/opt/sts/eclipse.ini"),
            Path.of("/opt/sts/../Eclipse/eclipse.ini"));
  }

  @Test
  void aWindowsLauncherLosesItsExtensionAndAnEclipseLauncherHasNoDuplicate() {
    assertThat(AgentSetup.iniCandidates(Path.of("/c/ide/eclipse.exe")))
        .containsExactly(Path.of("/c/ide/eclipse.ini"), Path.of("/c/ide/../Eclipse/eclipse.ini"));
  }

  @Test
  void theIniOfAMacBundleLiesNextToTheEclipseFolderOfTheApp(@TempDir Path tmp) throws Exception {
    Path macOs = Files.createDirectories(tmp.resolve("STS.app/Contents/MacOS"));
    Path eclipse = Files.createDirectories(tmp.resolve("STS.app/Contents/Eclipse"));
    Path ini = Files.writeString(eclipse.resolve("SpringToolSuite4.ini"), "-vmargs\n");
    Files.writeString(eclipse.resolve("eclipse.ini"), "-vmargs\n");

    assertThat(AgentSetup.writableIni(macOs.resolve("SpringToolSuite4")))
        .isEqualTo(ini.normalize());
  }

  @Test
  void withoutAnIniNamedAfterTheLauncherEclipseIniIsTheFallback(@TempDir Path tmp)
      throws Exception {
    Path ini = Files.writeString(tmp.resolve("eclipse.ini"), "-vmargs\n");

    assertThat(AgentSetup.writableIni(tmp.resolve("MyIde"))).isEqualTo(ini.normalize());
  }

  @Test
  void aMissingOrReadOnlyIniGivesNone(@TempDir Path tmp) throws Exception {
    assertThat(AgentSetup.writableIni(tmp.resolve("MyIde"))).isNull();

    Path ini = Files.writeString(tmp.resolve("MyIde.ini"), "-vmargs\n");
    assertThat(ini.toFile().setWritable(false)).isTrue();
    assertThat(AgentSetup.writableIni(tmp.resolve("MyIde"))).isNull();
  }

  @Test
  @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Windows cannot make a folder read-only")
  void aWritableIniInAReadOnlyFolderGivesNone(@TempDir Path tmp) throws Exception {
    // install writes the new content next to the ini first: the folder must take a new file.
    Path folder = Files.createDirectories(tmp.resolve("eclipse"));
    Files.writeString(folder.resolve("eclipse.ini"), "-vmargs\n");
    assertThat(folder.toFile().setWritable(false)).isTrue();
    try {
      // root writes into a read-only folder anyway.
      assumeThat(Files.isWritable(folder)).as("the folder is read-only for this user").isFalse();

      assertThat(AgentSetup.writableIni(folder.resolve("eclipse"))).isNull();
    } finally {
      folder.toFile().setWritable(true);
    }
  }

  @Test
  void theManualNoticeNamesTheExactLineAndTheIniFile() {
    Path agent = Path.of("/h/.glassbox/agents/glassbox-jdt-agent-2.0.0.jar");

    String message = AgentSetup.manualNotice(Path.of("/opt/sts/MyIde"), agent, false);

    assertThat(message)
        .contains(EclipseIni.agentLine(agent.toString()))
        .contains(Path.of("/opt/sts/MyIde.ini").toString())
        .contains("after -vmargs");
  }

  @Test
  void theLineOfTheManualNoticeIsTheOneTheIniCheckRecognisesOnWindows() {
    Path agent = Path.of("C:\\Users\\h\\.glassbox\\agents\\glassbox-jdt-agent-2.0.0.jar");

    String message = AgentSetup.manualNotice(Path.of("/opt/sts/MyIde"), agent, false);

    String line = "-javaagent:C:/Users/h/.glassbox/agents/glassbox-jdt-agent-2.0.0.jar";
    assertThat(message).contains(line).doesNotContain("\\Users");
    assertThat(EclipseIni.hasAgent(List.of("-vmargs", line), agent.toString())).isTrue();
  }

  @Test
  void theManualNoticeOfAnOutdatedAgentAsksToReplaceTheOldLine() {
    Path agent = Path.of("/h/.glassbox/agents/glassbox-jdt-agent-2.0.0.jar");

    String message = AgentSetup.manualNotice(Path.of("/opt/sts/MyIde"), agent, true);

    assertThat(message)
        .contains("older than the one of the installed plugin")
        .contains("Replace the -javaagent:")
        .contains(EclipseIni.agentLine(agent.toString()));
  }

  @Test
  void aManualNoticeIsDueForAnAddOrAnUpdateButNotForNothingToDo() {
    assertThat(AgentSetup.noticeDue(AgentJars.Action.ADD)).isTrue();
    assertThat(AgentSetup.noticeDue(AgentJars.Action.UPDATE)).isTrue();
    assertThat(AgentSetup.noticeDue(AgentJars.Action.NONE)).isFalse();
  }

  @Test
  void aManualNoticeIsShownAgainWhenTheActionOrTheAgentVersionChanges() {
    String shown = AgentSetup.noticeKey(AgentJars.Action.ADD, "2.0.0");

    assertThat(AgentSetup.noticeShown(shown, AgentSetup.noticeKey(AgentJars.Action.ADD, "2.0.0")))
        .isTrue();
    assertThat(
            AgentSetup.noticeShown(shown, AgentSetup.noticeKey(AgentJars.Action.UPDATE, "2.0.1")))
        .isFalse();
    assertThat(
            AgentSetup.noticeShown(shown, AgentSetup.noticeKey(AgentJars.Action.UPDATE, "2.0.0")))
        .isFalse();
    assertThat(AgentSetup.noticeShown(null, shown)).isFalse();
  }

  @Test
  void aReadOnlyIniOfTheLauncherIsNeverReplacedByAWritableFallback(@TempDir Path tmp)
      throws Exception {
    Path named = Files.writeString(tmp.resolve("MyIde.ini"), "-vmargs\n");
    Files.writeString(tmp.resolve("eclipse.ini"), "-vmargs\n");
    assertThat(named.toFile().setWritable(false)).isTrue();

    assertThat(AgentSetup.writableIni(tmp.resolve("MyIde"))).isNull();
  }

  @Test
  void withoutALauncherTheManualNoticeNamesTheIniOfTheInstallation() {
    Path agent = Path.of("/h/.glassbox/agents/glassbox-jdt-agent-2.0.0.jar");

    assertThat(AgentSetup.manualNotice(null, agent, false))
        .contains("the eclipse.ini of this installation")
        .contains(EclipseIni.agentLine(agent.toString()));
  }

  @Test
  void theQuestionOffersToAddTheMissingAgentOrToUpdateTheOlderOne() {
    Path ini = Path.of("/opt/eclipse/eclipse.ini");

    assertThat(AgentSetup.question(ini, false))
        .startsWith("The GlassBox agent is not active")
        .contains("Add it to " + ini + " and restart Eclipse?");
    assertThat(AgentSetup.buttons(false))
        .containsExactly("Add and Restart", "Not Now", "Don't Ask Again");
    assertThat(AgentSetup.question(ini, true))
        .contains("older than the one of the installed plugin")
        .contains("Update it in " + ini + " and restart Eclipse?");
    assertThat(AgentSetup.buttons(true)).containsExactly("Update and Restart", "Not Now");
  }

  @Test
  void addingTheAgentWritesItToTheIniAndRestartsNotNowChangesNothing(@TempDir Path tmp)
      throws Exception {
    Path ini = Files.writeString(tmp.resolve("eclipse.ini"), "-vmargs\n");
    Path agent = Path.of("/h/.glassbox/agents/glassbox-jdt-agent-2.0.0.jar");
    int[] restarts = {0};

    AgentSetup.answer(1, ini, agent, () -> restarts[0]++);
    assertThat(Files.readString(ini)).isEqualTo("-vmargs\n");
    assertThat(restarts[0]).isZero();

    AgentSetup.answer(0, ini, agent, () -> restarts[0]++);
    assertThat(Files.readString(ini))
        .isEqualTo("-vmargs\n" + EclipseIni.agentLine(agent.toString()) + "\n");
    assertThat(restarts[0]).isOne();
  }

  @Test
  void outsideEclipseThereIsNoAgentJarOfThePluginAndTheStartupLeavesTheIniAlone(@TempDir Path tmp)
      throws Exception {
    Path ini = Files.writeString(tmp.resolve("eclipse.ini"), "-vmargs\n");
    String launcher = System.getProperty("eclipse.launcher");
    System.setProperty("eclipse.launcher", tmp.resolve("eclipse").toString());
    try {
      assertThat(AgentSetup.bundledAgent()).isNull();

      new AgentSetup().earlyStartup();

      assertThat(Files.readString(ini)).isEqualTo("-vmargs\n");
    } finally {
      if (launcher == null) {
        System.clearProperty("eclipse.launcher");
      } else {
        System.setProperty("eclipse.launcher", launcher);
      }
    }
  }
}
