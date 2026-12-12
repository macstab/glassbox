/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

import org.eclipse.core.runtime.FileLocator;
import org.eclipse.core.runtime.Platform;
import org.eclipse.core.runtime.URIUtil;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IStartup;
import org.eclipse.ui.PlatformUI;
import org.jspecify.annotations.Nullable;
import org.osgi.framework.Bundle;
import org.osgi.service.prefs.BackingStoreException;

import com.macstab.glassbox.rules.AgentJars;

/**
 * Checks at startup that the GlassBox agent runs in this Eclipse, and that it is the one of the
 * installed plugin; without it the compiler reports opened members as not visible. If it is
 * missing, offers to add it to {@code eclipse.ini} and to restart; if an older one runs (the plugin
 * was updated, the agent is still the one of the old version), offers to update it the same way.
 */
public final class AgentSetup implements IStartup {

  private static final String AGENT = "lib/glassbox-jdt-agent.jar";
  private static final String PLUGIN = "com.macstab.glassbox.eclipse";
  private static final String DECLINED = "agentDeclined";

  private static final String ADD = "Add and Restart";
  private static final String UPDATE = "Update and Restart";
  private static final String NOT_NOW = "Not Now";
  private static final String NEVER = "Don't Ask Again";

  /** Creates the startup hook; Eclipse instantiates it. */
  public AgentSetup() {}

  @Override
  public void earlyStartup() {
    Path bundled = bundledAgent();
    Path ini = eclipseIni();
    if (bundled == null || ini == null) {
      return;
    }
    AgentJars.Action action =
        AgentJars.decide(runningAgent(), AgentJars.version(bundled), declined());
    Path agent = action == AgentJars.Action.NONE ? null : stableAgent(bundled);
    if (agent == null || alreadyConfigured(ini, agent)) {
      return;
    }
    boolean update = action == AgentJars.Action.UPDATE;
    PlatformUI.getWorkbench()
        .getDisplay()
        .asyncExec(() -> {
          String message =
              update
                  ? "The GlassBox agent that runs in this Eclipse is older than the one of the"
                      + " installed plugin.\n\nUpdate it in "
                      + ini
                      + " and restart Eclipse?"
                  : "The GlassBox agent is not active, so the compiler reports members opened"
                      + " by @GlassBox and @GlassBoxFor as not visible in tests.\n\nAdd it to "
                      + ini
                      + " and restart Eclipse?";
          String[] buttons =
              update ? new String[] {UPDATE, NOT_NOW} : new String[] {ADD, NOT_NOW, NEVER};
          int choice =
              new MessageDialog(
                      Display.getCurrent().getActiveShell(),
                      "GlassBox",
                      null,
                      message,
                      MessageDialog.QUESTION,
                      0,
                      buttons)
                  .open();
          if (choice == 0 && install(ini, agent)) {
            PlatformUI.getWorkbench().restart();
          } else if (choice == 2) {
            decline();
          }
        });
  }

  /** The agent publishes its version in a system property; agents of 1.x published "true". */
  static @Nullable String runningAgent() {
    Object marker = System.getProperties().get("com.macstab.glassbox.jdt.hooks");
    return marker == null ? null : marker.toString();
  }

  /** Whether the agent runs. */
  static boolean agentRuns() {
    return runningAgent() != null;
  }

  private static IEclipsePreferences preferences() {
    return InstanceScope.INSTANCE.getNode(PLUGIN);
  }

  /** Whether the user chose not to be asked to add the agent. */
  static boolean declined() {
    return preferences().getBoolean(DECLINED, false);
  }

  /** Remembers, across restarts, that the user does not want to be asked to add the agent. */
  static void decline() {
    try {
      preferences().putBoolean(DECLINED, true);
      preferences().flush();
    } catch (BackingStoreException e) {
      Platform.getLog(AgentSetup.class).error("GlassBox: cannot save the choice", e);
    }
  }

  /** Whether {@code eclipse.ini} already names this agent; only a restart is missing then. */
  private static boolean alreadyConfigured(Path ini, Path agent) {
    try {
      return EclipseIni.hasAgent(Files.readAllLines(ini, StandardCharsets.UTF_8), agent.toString());
    } catch (IOException e) {
      return false;
    }
  }

  /**
   * Rewrites {@code eclipse.ini} with the agent, keeping its line separator; a crash during the
   * write leaves the original file in place, since the new content lands in a temporary file that
   * replaces it only once it is complete.
   */
  static boolean install(Path ini, Path agent) {
    try {
      String text = Files.readString(ini, StandardCharsets.UTF_8);
      String separator = text.contains("\r\n") ? "\r\n" : "\n";
      List<String> lines = List.of(text.split("\r\n|\n", -1));
      boolean trailingNewline = !lines.isEmpty() && lines.get(lines.size() - 1).isEmpty();
      List<String> body = trailingNewline ? lines.subList(0, lines.size() - 1) : lines;
      List<String> withAgent = EclipseIni.withAgent(body, agent.toString());
      String content = String.join(separator, withAgent) + (trailingNewline ? separator : "");
      writeAtomically(ini, content);
      return true;
    } catch (IOException e) {
      Platform.getLog(AgentSetup.class).error("GlassBox: cannot update " + ini, e);
      return false;
    }
  }

  private static void writeAtomically(Path target, String content) throws IOException {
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
          source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (AtomicMoveNotSupportedException e) {
      Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
    }
  }

  private static @Nullable Path eclipseIni() {
    String launcher = System.getProperty("eclipse.launcher");
    if (launcher == null) {
      return null;
    }
    Path directory = Path.of(launcher).getParent();
    for (Path candidate :
        List.of(directory.resolve("eclipse.ini"), directory.resolve("../Eclipse/eclipse.ini"))) {
      if (Files.isWritable(candidate)) {
        return candidate.normalize();
      }
    }
    return null;
  }

  /** The agent jar inside the plugin, or {@code null} if it cannot be located. */
  private static @Nullable Path bundledAgent() {
    Bundle bundle = Platform.getBundle(PLUGIN);
    URL entry = bundle == null ? null : bundle.getEntry(AGENT);
    if (entry == null) {
      return null;
    }
    try {
      return Path.of(URIUtil.toURI(FileLocator.toFileURL(entry)));
    } catch (IOException | URISyntaxException e) {
      Platform.getLog(AgentSetup.class).error("GlassBox: cannot locate the agent jar", e);
      return null;
    }
  }

  /**
   * Copies the agent bundled with the plugin to a stable location outside the OSGi bundle cache, so
   * {@code eclipse.ini} keeps working after an uninstall, an update or a cache clean.
   */
  private static @Nullable Path stableAgent(Path bundled) {
    try {
      Path home = Path.of(System.getProperty("user.home"));
      String fileName = "glassbox-jdt-agent-" + Platform.getBundle(PLUGIN).getVersion() + ".jar";
      return stableAgentPath(home, bundled, fileName);
    } catch (IOException e) {
      Platform.getLog(AgentSetup.class).error("GlassBox: cannot copy the agent jar", e);
      return null;
    }
  }

  /**
   * Copies {@code bundled} to {@code <home>/.glassbox/agents/<fileName>} (temp file + atomic move);
   * reuses the file already there if it is identical, so a restart does not copy again.
   */
  static Path stableAgentPath(Path home, Path bundled, String fileName) throws IOException {
    Path target = home.resolve(".glassbox").resolve("agents").resolve(fileName);
    if (Files.isRegularFile(target)
        && Files.size(target) == Files.size(bundled)
        && Files.mismatch(target, bundled) < 0) {
      return target;
    }
    Files.createDirectories(target.getParent());
    Path tmp = Files.createTempFile(target.getParent(), fileName, ".tmp");
    try {
      Files.copy(bundled, tmp, StandardCopyOption.REPLACE_EXISTING);
      move(tmp, target);
    } finally {
      Files.deleteIfExists(tmp);
    }
    return target;
  }
}
