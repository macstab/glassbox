/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.eclipse.core.runtime.FileLocator;
import org.eclipse.core.runtime.Platform;
import org.eclipse.jface.dialogs.MessageDialog;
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
    if (ini == null || agent == null) {
      return;
    }
    PlatformUI.getWorkbench()
        .getDisplay()
        .asyncExec(() -> {
          boolean add =
              MessageDialog.openQuestion(
                  PlatformUI.getWorkbench().getActiveWorkbenchWindow().getShell(),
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

  static boolean install(Path ini, Path agent) {
    try {
      List<String> lines = Files.readAllLines(ini, StandardCharsets.UTF_8);
      Files.write(ini, EclipseIni.withAgent(lines, agent.toString()), StandardCharsets.UTF_8);
      return true;
    } catch (IOException e) {
      Platform.getLog(AgentSetup.class).error("GlassBox: cannot update " + ini, e);
      return false;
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

  private static @Nullable Path agentJar() {
    Bundle bundle = Platform.getBundle("com.macstab.glassbox.eclipse");
    URL entry = bundle == null ? null : bundle.getEntry(AGENT);
    try {
      return entry == null ? null : Path.of(FileLocator.toFileURL(entry).toURI());
    } catch (IOException | URISyntaxException e) {
      return null;
    }
  }
}
