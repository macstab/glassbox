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
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IStartup;
import org.eclipse.ui.PlatformUI;
import org.jspecify.annotations.Nullable;
import org.osgi.framework.Bundle;

/**
 * Checks at startup that the GlassBox agent runs in this Eclipse; without it the compiler reports
 * opened members as not visible. If it is missing, offers to add it to {@code eclipse.ini} and to
 * restart.
 */
public final class AgentSetup implements IStartup {

  private static final String AGENT = "lib/glassbox-jdt-agent.jar";

  /** Creates the startup hook; Eclipse instantiates it. */
  public AgentSetup() {}

  @Override
  public void earlyStartup() {
    if (agentRuns()) {
      return;
    }
    Path ini = eclipseIni();
    Path agent = agentJar();
    if (ini == null || agent == null || alreadyConfigured(ini, agent)) {
      return;
    }
    PlatformUI.getWorkbench()
        .getDisplay()
        .asyncExec(() -> {
          boolean add =
              MessageDialog.openQuestion(
                  Display.getCurrent().getActiveShell(),
                  "GlassBox",
                  "The GlassBox agent is not active, so the compiler reports members opened by"
                      + " @GlassBox and @GlassBoxFor as not visible in tests.\n\nAdd it to "
                      + ini
                      + " and restart Eclipse?");
          if (add && install(ini, agent)) {
            PlatformUI.getWorkbench().restart();
          }
        });
  }

  /** The agent publishes the handles of its hooks in the system properties. */
  static boolean agentRuns() {
    return System.getProperties().get("com.macstab.glassbox.jdt.hooks") != null;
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

  /**
   * Copies the agent bundled with the plugin to a stable location outside the OSGi bundle cache, so
   * {@code eclipse.ini} keeps working after an uninstall, an update or a cache clean.
   */
  private static @Nullable Path agentJar() {
    Bundle bundle = Platform.getBundle("com.macstab.glassbox.eclipse");
    URL entry = bundle == null ? null : bundle.getEntry(AGENT);
    if (entry == null) {
      return null;
    }
    try {
      Path bundled = Path.of(URIUtil.toURI(FileLocator.toFileURL(entry)));
      Path home = Path.of(System.getProperty("user.home"));
      String fileName = "glassbox-jdt-agent-" + bundle.getVersion() + ".jar";
      return stableAgentPath(home, bundled, fileName);
    } catch (IOException | URISyntaxException e) {
      Platform.getLog(AgentSetup.class).error("GlassBox: cannot locate the agent jar", e);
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
