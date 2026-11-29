/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.ArrayList;
import java.util.List;

/**
 * The {@code eclipse.ini} lines with the GlassBox agent: the agent goes after {@code -vmargs},
 * where JVM options belong; an older GlassBox agent is replaced, other agents stay.
 */
final class EclipseIni {

  private EclipseIni() {}

  static List<String> withAgent(List<String> lines, String agentPath) {
    List<String> result = withoutAgent(lines);
    String line = "-javaagent:" + agentPath.replace('\\', '/');
    int vmargs = result.indexOf("-vmargs");
    if (vmargs < 0) {
      result.add("-vmargs");
      result.add(line);
    } else {
      result.add(vmargs + 1, line);
    }
    return result;
  }

  static List<String> withoutAgent(List<String> lines) {
    List<String> result = new ArrayList<>();
    for (String line : lines) {
      String trimmed = line.trim();
      if (!(trimmed.startsWith("-javaagent:") && trimmed.contains("glassbox-jdt"))) {
        result.add(line);
      }
    }
    return result;
  }

  static boolean hasAgent(List<String> lines, String agentPath) {
    return lines.contains("-javaagent:" + agentPath.replace('\\', '/'));
  }
}
