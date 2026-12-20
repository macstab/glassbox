/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Component;
import java.awt.Container;
import java.awt.EventQueue;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import javax.swing.AbstractButton;
import javax.swing.JLabel;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.openide.util.NbPreferences;

/** The startup check: the notification it shows and what its buttons do. */
class AgentCheckOfferTest {

  private static final String MARKER = "com.macstab.glassbox.javac.hooks";

  @TempDir Path dir;

  @BeforeEach
  void noAgentRunsAndNothingWasDeclined() throws Exception {
    // The default lookup of the test JVM, with the services this module's tests register.
    HintTest.create();
    NbPreferences.forModule(AgentCheck.class).remove("agentDeclined");
    System.clearProperty(MARKER);
    RecordingNotifications.clear();
  }

  @AfterEach
  void restore() {
    NbPreferences.forModule(AgentCheck.class).remove("agentDeclined");
    System.clearProperty(MARKER);
    System.clearProperty("netbeans.home");
    System.clearProperty("netbeans.user");
    LocatedAgent.jar = null;
    RecordingNotifications.clear();
  }

  @Test
  void withoutTheModulesAgentJarNothingIsShown() throws Exception {
    LocatedAgent.jar = null;

    runCheck();

    assertThat(RecordingNotifications.SHOWN).isEmpty();
  }

  @Test
  void aMissingAgentIsOfferedWithTheChoiceToNeverAskAgain() throws Exception {
    LocatedAgent.jar = agentJar("2.0.0").toFile();

    runCheck();

    RecordingNotifications.Shown shown = onlyNotification();
    assertThat(shown.title).isEqualTo("GlassBox: the javac agent is not active");
    assertThat(labels(shown.details))
        .containsExactly("<html>" + AgentCheck.offer(false).text() + "</html>");
    assertThat(buttons(shown.details)).containsExactly("Add", "Don't Ask Again");
  }

  @Test
  void anAgentOfTheModulesOwnVersionNeedsNothing() throws Exception {
    LocatedAgent.jar = agentJar("2.0.0").toFile();
    System.setProperty(MARKER, "2.0.0");

    runCheck();

    assertThat(RecordingNotifications.SHOWN).isEmpty();
  }

  @Test
  void anOlderAgentIsOfferedAnUpdateThatCannotBeDeclined() throws Exception {
    LocatedAgent.jar = agentJar("2.0.0").toFile();
    System.setProperty(MARKER, "1.0.0");

    runCheck();

    RecordingNotifications.Shown shown = onlyNotification();
    assertThat(shown.title).isEqualTo("GlassBox: the javac agent is older than the module");
    assertThat(buttons(shown.details)).containsExactly("Update");
  }

  @Test
  void neverAskAgainIsRememberedAndClosesTheNotification() throws Exception {
    LocatedAgent.jar = agentJar("2.0.0").toFile();
    runCheck();
    RecordingNotifications.Shown shown = onlyNotification();

    click(shown.details, "Don't Ask Again");

    assertThat(shown.cleared).isTrue();
    assertThat(AgentCheck.declined()).isTrue();
    RecordingNotifications.clear();
    runCheck();
    assertThat(RecordingNotifications.SHOWN).isEmpty();
  }

  @Test
  void addPutsTheAgentIntoNetbeansConfAndAsksForARestart() throws Exception {
    LocatedAgent.jar = agentJar("2.0.0").toFile();
    Path etc = Files.createDirectories(dir.resolve("install/etc"));
    Path conf = Files.writeString(etc.resolve("netbeans.conf"), "netbeans_default_options=\"\"\n");
    System.setProperty("netbeans.home", dir.resolve("install/platform").toString());
    System.setProperty("netbeans.user", dir.resolve("no-user-dir").toString());
    String home = System.getProperty("user.home");
    System.setProperty("user.home", Files.createDirectory(dir.resolve("home")).toString());
    try {
      runCheck();
      RecordingNotifications.Shown offer = onlyNotification();

      click(offer.details, "Add");

      assertThat(offer.cleared).isTrue();
      RecordingNotifications.Shown restart = awaitNotification(2);
      assertThat(restart.title).isEqualTo("GlassBox: restart to activate the javac agent");
      assertThat(restart.text).startsWith(conf.toFile().getAbsolutePath());
      assertThat(Files.readString(conf))
          .contains("-J-javaagent:" + dir.resolve("home/.glassbox/agents").toFile().getPath());
    } finally {
      System.setProperty("user.home", home);
    }
  }

  @Test
  void theButtonsWorkEvenIfTheDisplayerReturnedNoNotification() throws Exception {
    LocatedAgent.jar = agentJar("2.0.0").toFile();
    RecordingNotifications.answerNull = true;
    runCheck();

    click(onlyNotification().details, "Don't Ask Again");

    assertThat(AgentCheck.declined()).isTrue();
  }

  @Test
  void anAgentJarThatCannotBeCopiedIsReportedWithTheReason() {
    Path missing = dir.resolve("gone/glassbox-javac-agent.jar");

    AgentCheck.Notice notice =
        AgentCheck.applyAndDescribe(List.of(), missing.toFile(), dir.toFile());

    assertThat(notice.title()).isEqualTo("GlassBox: could not update netbeans.conf");
    assertThat(notice.text()).contains(missing.toString());
  }

  @Test
  void withoutAUserDirectoryOnlyTheInstallationsConfIsTried() throws IOException {
    Path etc = Files.createDirectories(dir.resolve("install/etc"));
    Path conf = Files.writeString(etc.resolve("netbeans.conf"), "netbeans_default_options=\"\"\n");
    System.setProperty("netbeans.home", dir.resolve("install/platform").toString());
    System.clearProperty("netbeans.user");

    assertThat(AgentCheck.confFiles()).containsExactly(conf.toFile());
  }

  /** Runs the check as NetBeans does at startup, then lets the event thread show its result. */
  private static void runCheck() throws Exception {
    new AgentCheck().run();
    EventQueue.invokeAndWait(() -> {});
  }

  private static RecordingNotifications.Shown onlyNotification() {
    assertThat(RecordingNotifications.SHOWN).hasSize(1);
    return RecordingNotifications.SHOWN.get(0);
  }

  private static RecordingNotifications.Shown awaitNotification(int count) throws Exception {
    for (int i = 0; i < 200 && RecordingNotifications.SHOWN.size() < count; i++) {
      Thread.sleep(50);
    }
    assertThat(RecordingNotifications.SHOWN).hasSize(count);
    return RecordingNotifications.SHOWN.get(count - 1);
  }

  private static void click(Container details, String button) throws Exception {
    EventQueue.invokeAndWait(() -> {
      for (Component child : details.getComponents()) {
        if (child instanceof AbstractButton candidate && button.equals(candidate.getText())) {
          candidate.doClick();
        }
      }
    });
  }

  private static List<String> buttons(Container details) {
    List<String> result = new ArrayList<>();
    for (Component child : details.getComponents()) {
      if (child instanceof AbstractButton button) {
        result.add(button.getText());
      }
    }
    return result;
  }

  private static List<String> labels(Container details) {
    List<String> result = new ArrayList<>();
    for (Component child : details.getComponents()) {
      if (child instanceof JLabel label) {
        result.add(label.getText());
      }
    }
    return result;
  }

  private Path agentJar(String version) throws IOException {
    Path jar =
        Files.createDirectories(dir.resolve("module/ext")).resolve("glassbox-javac-agent.jar");
    Manifest manifest = new Manifest();
    manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
    manifest.getMainAttributes().put(Attributes.Name.IMPLEMENTATION_VERSION, version);
    try (OutputStream out = Files.newOutputStream(jar);
        JarOutputStream ignored = new JarOutputStream(out, manifest)) {
      // only the manifest
    }
    return jar;
  }
}
