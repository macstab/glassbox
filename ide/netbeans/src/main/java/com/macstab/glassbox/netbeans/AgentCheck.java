/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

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

import org.openide.awt.NotificationDisplayer;
import org.openide.modules.InstalledFileLocator;
import org.openide.modules.OnStart;

/**
 * Checks, when the IDE starts, that the GlassBox javac agent is active; if not, shows a
 * notification that offers to add it to {@code netbeans.conf}.
 */
@OnStart
public final class AgentCheck implements Runnable {

  private static final String AGENT_JAR = "modules/ext/glassbox-javac-agent.jar";

  /** Creates the check; NetBeans instantiates it at startup. */
  public AgentCheck() {}

  private static final String CODE_NAME_BASE = "com.macstab.glassbox.netbeans";

  @Override
  public void run() {
    if (System.getProperty("com.macstab.glassbox.javac.hooks") != null) {
      return;
    }
    File agentJar = InstalledFileLocator.getDefault().locate(AGENT_JAR, CODE_NAME_BASE, false);
    if (agentJar == null) {
      return;
    }
    NotificationDisplayer.getDefault()
        .notify(
            "GlassBox: the javac agent is not active",
            null,
            "Test code that opens members with @GlassBox or @GlassBoxFor needs the GlassBox javac"
                + " agent, or the editor will keep flagging them as errors. Click to add it to"
                + " netbeans.conf.",
            event -> applyAndSuggestRestart(agentJar));
  }

  private void applyAndSuggestRestart(File agentJar) {
    File conf = writableConfFile();
    if (conf == null) {
      NotificationDisplayer.getDefault()
          .notify(
              "GlassBox: could not update netbeans.conf",
              null,
              "Add -J-javaagent:"
                  + agentJar.getAbsolutePath()
                  + " to netbeans_default_options"
                  + " yourself.",
              null);
      return;
    }
    try {
      File stableJar = stableAgentJar(agentJar, new File(System.getProperty("user.home")));
      String updated =
          NetbeansConfEditor.withAgent(
              Files.readString(conf.toPath(), StandardCharsets.UTF_8), stableJar.getAbsolutePath());
      writeAtomically(conf.toPath(), updated);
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
