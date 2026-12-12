/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import java.awt.FlowLayout;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.prefs.Preferences;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.UIManager;

import org.openide.awt.NotificationDisplayer;
import org.openide.modules.InstalledFileLocator;
import org.openide.modules.OnStart;
import org.openide.util.NbPreferences;

import com.macstab.glassbox.rules.AgentJars;

/**
 * Checks, when the IDE starts, that the GlassBox javac agent is active and is the one of the
 * installed module; if not, shows a notification that offers to add it to {@code netbeans.conf}, or
 * to update it after the module was updated. The offer to add it can be turned off for good.
 */
@OnStart
public final class AgentCheck implements Runnable {

  private static final String AGENT_JAR = "modules/ext/glassbox-javac-agent.jar";
  private static final String MARKER = "com.macstab.glassbox.javac.hooks";
  private static final String DECLINED = "agentDeclined";

  /** Creates the check; NetBeans instantiates it at startup. */
  public AgentCheck() {}

  private static final String CODE_NAME_BASE = "com.macstab.glassbox.netbeans";

  @Override
  public void run() {
    File agentJar = InstalledFileLocator.getDefault().locate(AGENT_JAR, CODE_NAME_BASE, false);
    if (agentJar == null) {
      return;
    }
    AgentJars.Action action =
        AgentJars.decide(
            System.getProperty(MARKER), AgentJars.version(agentJar.toPath()), declined());
    if (action == AgentJars.Action.NONE) {
      return;
    }
    boolean update = action == AgentJars.Action.UPDATE;
    String title =
        update
            ? "GlassBox: the javac agent is older than the module"
            : "GlassBox: the javac agent is not active";
    String text =
        update
            ? "The GlassBox javac agent that runs is the one of an earlier version of the module."
                + " Update it in netbeans.conf."
            : "Test code that opens members with @GlassBox or @GlassBoxFor needs the GlassBox javac"
                + " agent, or the editor will keep flagging them as errors. Add it to"
                + " netbeans.conf.";
    NotificationDisplayer.getDefault()
        .notify(
            title,
            UIManager.getIcon("OptionPane.informationIcon"),
            details(text, agentJar, update),
            details(text, agentJar, update),
            NotificationDisplayer.Priority.NORMAL);
  }

  private JComponent details(String text, File agentJar, boolean update) {
    JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEADING));
    panel.add(new JLabel("<html>" + text + "</html>"));
    JButton add = new JButton(update ? "Update netbeans.conf" : "Add to netbeans.conf");
    add.addActionListener(event -> applyAndSuggestRestart(agentJar));
    panel.add(add);
    if (!update) {
      JButton never = new JButton("Don't ask again");
      never.addActionListener(event -> decline());
      panel.add(never);
    }
    return panel;
  }

  private static Preferences preferences() {
    return NbPreferences.forModule(AgentCheck.class);
  }

  /** Whether the user chose not to be asked to add the agent. */
  static boolean declined() {
    return preferences().getBoolean(DECLINED, false);
  }

  /** Remembers, across restarts, that the user does not want to be asked to add the agent. */
  static void decline() {
    preferences().putBoolean(DECLINED, true);
  }

  private void applyAndSuggestRestart(File agentJar) {
    File conf = writableConfFile();
    try {
      if (conf == null
          || !addToConf(
              conf, stableAgentJar(agentJar, new File(System.getProperty("user.home"))))) {
        addYourself(agentJar);
        return;
      }
      NotificationDisplayer.getDefault()
          .notify(
              "GlassBox: restart to activate the javac agent",
              null,
              conf.getAbsolutePath() + " was updated; restart the IDE to apply it.",
              null);
    } catch (IOException e) {
      NotificationDisplayer.getDefault()
          .notify("GlassBox: could not update netbeans.conf", null, e.getMessage(), null);
    }
  }

  /**
   * Adds the agent to the {@code netbeans_default_options} of a {@code netbeans.conf}.
   *
   * @param conf the file
   * @param agentJar the agent jar to start
   * @return {@code false} if the file has no {@code netbeans_default_options} line to add it to, as
   *     a {@code netbeans.conf} of the user directory usually has none; it is left as it is
   * @throws IOException if the file cannot be read or replaced
   */
  static boolean addToConf(File conf, File agentJar) throws IOException {
    String updated;
    try {
      updated =
          NetbeansConfEditor.withAgent(
              Files.readString(conf.toPath(), StandardCharsets.UTF_8), agentJar.getAbsolutePath());
    } catch (IllegalArgumentException e) {
      return false;
    }
    writeAtomically(conf.toPath(), updated);
    return true;
  }

  private static void addYourself(File agentJar) {
    NotificationDisplayer.getDefault()
        .notify(
            "GlassBox: could not update netbeans.conf",
            null,
            "Add -J-javaagent:"
                + agentJar.getAbsolutePath()
                + " to netbeans_default_options yourself.",
            null);
  }

  /**
   * Copies the agent jar to a stable location outside the module (the module's own {@code
   * modules/ext} jar disappears if the plugin is ever uninstalled, which would then stop the JVM
   * from starting with "Error opening zip file"). The copy is named by its content, so an update
   * never overwrites the jar a running IDE has loaded (Windows locks it), and repeated startups
   * reuse it.
   *
   * @param source the agent jar inside the module
   * @param homeDir the directory the stable copy lives under (normally the user's home)
   * @return the stable copy, {@code <homeDir>/.glassbox/agents/glassbox-javac-agent-<hash>.jar}
   */
  static File stableAgentJar(File source, File homeDir) throws IOException {
    File target =
        new File(
            new File(homeDir, ".glassbox/agents"),
            "glassbox-javac-agent-" + contentHash(source.toPath()) + ".jar");
    if (target.isFile() && Files.mismatch(source.toPath(), target.toPath()) < 0) {
      return target;
    }
    Files.createDirectories(target.getParentFile().toPath());
    Path tmp =
        Files.createTempFile(target.getParentFile().toPath(), "glassbox-javac-agent", ".jar.tmp");
    try {
      Files.copy(source.toPath(), tmp, StandardCopyOption.REPLACE_EXISTING);
      move(tmp, target.toPath());
    } finally {
      Files.deleteIfExists(tmp);
    }
    return target;
  }

  /** The first 12 hex digits of the SHA-256 of a file. */
  private static String contentHash(Path file) throws IOException {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
      return HexFormat.of().formatHex(digest, 0, 6);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("every JDK has SHA-256", e);
    }
  }

  /**
   * Replaces a file by writing a temporary file next to it first: a crash in between leaves the
   * original in place, never a half-written {@code netbeans.conf}.
   */
  static void writeAtomically(Path target, String content) throws IOException {
    Path tmp = Files.createTempFile(target.getParent(), target.getFileName().toString(), ".tmp");
    try {
      Files.writeString(tmp, content, StandardCharsets.UTF_8);
      move(tmp, target);
    } finally {
      Files.deleteIfExists(tmp);
    }
  }

  private static void move(Path source, Path target) throws IOException {
    try {
      Files.move(
          source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } catch (AtomicMoveNotSupportedException e) {
      Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
    }
  }

  /**
   * The {@code netbeans.conf} to edit: the installation's own file if it is writable, otherwise the
   * user directory's copy.
   *
   * @return the file, or {@code null} if neither is usable
   */
  static File writableConfFile() {
    String home = System.getProperty("netbeans.home");
    if (home != null) {
      File installConf = new File(new File(home).getParentFile(), "etc/netbeans.conf");
      if (installConf.canWrite()) {
        return installConf;
      }
    }
    String userDir = System.getProperty("netbeans.user");
    if (userDir == null) {
      return null;
    }
    File userConf = new File(userDir, "etc/netbeans.conf");
    return userConf.isFile() && userConf.canWrite() ? userConf : null;
  }
}
