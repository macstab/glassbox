/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.prefs.Preferences;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.UIManager;

import org.openide.awt.Notification;
import org.openide.awt.NotificationDisplayer;
import org.openide.modules.InstalledFileLocator;
import org.openide.modules.OnStart;
import org.openide.util.NbPreferences;
import org.openide.util.RequestProcessor;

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
    Offer offer = offer(action == AgentJars.Action.UPDATE);
    // Swing components belong to the event thread; @OnStart runs on another one.
    EventQueue.invokeLater(() -> show(offer, agentJar));
  }

  private void show(Offer offer, File agentJar) {
    AtomicReference<Notification> shown = new AtomicReference<>();
    Runnable clear =
        () -> {
          Notification notification = shown.get();
          if (notification != null) {
            notification.clear();
          }
        };
    JComponent details = details(offer, agentJar, clear);
    shown.set(
        NotificationDisplayer.getDefault()
            .notify(
                offer.title(),
                UIManager.getIcon("OptionPane.informationIcon"),
                details,
                details,
                NotificationDisplayer.Priority.NORMAL));
  }

  /**
   * What the notification says and offers.
   *
   * @param title the notification's title
   * @param text what is wrong and what to do
   * @param button the label of the button that edits {@code netbeans.conf}
   * @param canDecline whether the user may turn the offer off for good: not for an update, which
   *     only repeats until the agent is the one of the module
   */
  record Offer(String title, String text, String button, boolean canDecline) {}

  static Offer offer(boolean update) {
    return update
        ? new Offer(
            "GlassBox: the javac agent is older than the module",
            "The GlassBox javac agent that is running comes from an older version of the module."
                + " Update it in netbeans.conf.",
            "Update",
            false)
        : new Offer(
            "GlassBox: the javac agent is not active",
            "Test code that opens members with @GlassBox or @GlassBoxFor needs the GlassBox javac"
                + " agent, or the editor will keep flagging them as errors. Add it to"
                + " netbeans.conf.",
            "Add",
            true);
  }

  private JComponent details(Offer offer, File agentJar, Runnable clear) {
    JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEADING));
    panel.add(new JLabel("<html>" + offer.text() + "</html>"));
    JButton add = new JButton(offer.button());
    add.addActionListener(event -> {
      clear.run();
      // Copying the jar and rewriting netbeans.conf are file work, not for the event thread.
      RequestProcessor.getDefault().post(() -> applyAndSuggestRestart(agentJar));
    });
    panel.add(add);
    if (offer.canDecline()) {
      JButton never = new JButton("Don't Ask Again");
      never.addActionListener(event -> {
        decline();
        clear.run();
      });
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
    Notice notice =
        applyAndDescribe(confFiles(), agentJar, new File(System.getProperty("user.home")));
    NotificationDisplayer.getDefault().notify(notice.title(), null, notice.text(), null);
  }

  /** What the user is told after the button was pressed. */
  record Notice(String title, String text) {}

  /**
   * Puts the agent, from a stable copy of the agent jar, into the conf the launcher reads last that
   * has a {@code netbeans_default_options} line, and says what happened, or what the user has to do
   * instead. The launcher reads the confs in turn and the last {@code netbeans_default_options}
   * replaces every earlier one, so a failed write does not move on to an earlier conf: the agent
   * there would never start. The copy is made first, so the line to add by hand names the jar that
   * outlives the module, never the one inside it.
   *
   * @param confs the confs in the order the launcher reads them, as {@link #confFiles()} lists them
   */
  static Notice applyAndDescribe(List<File> confs, File agentJar, File home) {
    File stable;
    try {
      stable = stableAgentJar(agentJar, home);
    } catch (IOException e) {
      return new Notice("GlassBox: could not update netbeans.conf", e.getMessage());
    }
    String reason = "";
    for (File conf : confs.reversed()) {
      try {
        if (addToConf(conf, stable)) {
          return new Notice(
              "GlassBox: restart to activate the javac agent",
              conf.getAbsolutePath() + " was updated; restart the IDE to apply it.");
        }
      } catch (IOException e) {
        reason = " (" + e.getMessage() + ")";
        break;
      }
    }
    return new Notice(
        "GlassBox: could not update netbeans.conf",
        "Add "
            + NetbeansConfEditor.agentOption(stable.getAbsolutePath())
            + " to netbeans_default_options yourself"
            + reason
            + ".");
  }

  /**
   * Adds the agent to the {@code netbeans_default_options} of a {@code netbeans.conf}.
   *
   * @param conf the file
   * @param agentJar the agent jar to start
   * @return {@code false} if the file has no {@code netbeans_default_options} line to add it to, as
   *     a {@code netbeans.conf} of the user directory usually has none; it is left as it is
   * @throws IOException if the file cannot be read or replaced, or its line is in a form that
   *     cannot be rewritten safely
   */
  static boolean addToConf(File conf, File agentJar) throws IOException {
    String updated;
    try {
      updated =
          NetbeansConfEditor.withAgent(
              Files.readString(conf.toPath(), StandardCharsets.UTF_8), agentJar.getAbsolutePath());
    } catch (IllegalArgumentException e) {
      return false;
    } catch (IllegalStateException e) {
      // The launcher uses this assignment, so no earlier conf is an alternative: the user is told.
      throw new IOException(e.getMessage(), e);
    }
    writeAtomically(conf.toPath(), updated);
    return true;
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
      copyPermissions(target, tmp);
      move(tmp, target);
    } finally {
      Files.deleteIfExists(tmp);
    }
  }

  /**
   * Gives a file the POSIX permissions of another, where the file system has them: a temporary file
   * is created readable by its owner only, and the launcher of every other user of a shared
   * installation must still read the {@code netbeans.conf} that replaces the original.
   */
  static void copyPermissions(Path from, Path to) throws IOException {
    if (Files.getFileAttributeView(from, PosixFileAttributeView.class) != null) {
      Files.setPosixFilePermissions(to, Files.getPosixFilePermissions(from));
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
   * The {@code netbeans.conf} files in the order the launcher reads them: the installation's own,
   * then the user directory's copy.
   */
  static List<File> confFiles() {
    List<File> files = new ArrayList<>();
    String home = System.getProperty("netbeans.home");
    if (home != null) {
      File installConf = new File(new File(home).getParentFile(), "etc/netbeans.conf");
      if (installConf.isFile()) {
        files.add(installConf);
      }
    }
    String userDir = System.getProperty("netbeans.user");
    if (userDir != null) {
      File userConf = new File(userDir, "etc/netbeans.conf");
      if (userConf.isFile()) {
        files.add(userConf);
      }
    }
    return files;
  }
}
