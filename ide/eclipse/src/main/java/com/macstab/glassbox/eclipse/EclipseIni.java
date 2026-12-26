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
    String line = agentLine(agentPath);
    int vmargs = indexOfVmargs(result);
    if (vmargs < 0) {
      result.add("-vmargs");
      result.add(line);
    } else {
      result.add(vmargs + 1, line);
    }
    return result;
  }

  private static int indexOfVmargs(List<String> lines) {
    for (int i = 0; i < lines.size(); i++) {
      if (lines.get(i).trim().equals("-vmargs")) {
        return i;
      }
    }
    return -1;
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

  /** Also a line written by hand on Windows, with backslashes or trailing blanks, counts. */
  static boolean hasAgent(List<String> lines, String agentPath) {
    String wanted = agentLine(agentPath);
    return lines.stream().anyMatch(line -> line.trim().replace('\\', '/').equals(wanted));
  }

  /** The agent line, with forward slashes on every platform, as it is written and recognised. */
  static String agentLine(String agentPath) {
    return "-javaagent:" + agentPath.replace('\\', '/');
  }
}
