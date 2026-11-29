/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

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
  private static final String CODE_NAME_BASE = "com.macstab.glassbox.netbeans";

  @Override
  public void run() {
    if (System.getProperties().get("com.macstab.glassbox.javac.hooks") != null) {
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
      String updated =
          NetbeansConfEditor.withAgent(
              Files.readString(conf.toPath(), StandardCharsets.UTF_8), agentJar.getAbsolutePath());
      Files.writeString(conf.toPath(), updated, StandardCharsets.UTF_8);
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
