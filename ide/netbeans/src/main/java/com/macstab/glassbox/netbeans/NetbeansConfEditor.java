/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import java.util.Optional;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * Edits the {@code netbeans_default_options} line of {@code etc/netbeans.conf}: inserts or replaces
 * the {@code -J-javaagent:} option that starts the GlassBox javac agent, without disturbing the
 * other options.
 */
public final class NetbeansConfEditor {

  // Only an assignment that starts its line: a commented-out one is not read by the launcher.
  private static final Pattern OPTIONS_LINE =
      Pattern.compile(
          "^[ \\t]*netbeans_default_options\\s*=\\s*\"((?:[^\"\\\\]|\\\\.)*)\"", Pattern.MULTILINE);
  // Either form the launcher accepts: unquoted (no spaces) or escaped-double-quoted (NetBeans'
  // own documented way to put a path with spaces into netbeans_default_options).
  private static final Pattern AGENT_OPTION =
      Pattern.compile(
          "-J-javaagent:(?:\\\\\"[^\"]*glassbox-javac-agent[^\"]*\\\\\""
              + "|\\S*glassbox-javac-agent\\S*)");

  private NetbeansConfEditor() {}

  /**
   * Tells whether the {@code netbeans_default_options} value already starts the agent.
   *
   * @param conf the content of {@code netbeans.conf}
   * @return {@code true} if an agent option is present
   */
  public static boolean hasAgent(String conf) {
    return optionsLine(conf).filter(line -> AGENT_OPTION.matcher(line.group(1)).find()).isPresent();
  }

  /**
   * Adds the agent option, replacing an earlier GlassBox agent option if there is one; every other
   * option stays untouched. Calling this again with the same path changes nothing.
   *
   * @param conf the content of {@code netbeans.conf}
   * @param agentJarPath the absolute path of the javac agent jar
   * @return the new content
   */
  public static String withAgent(String conf, String agentJarPath) {
    MatchResult line =
        optionsLine(conf)
            .orElseThrow(() ->
                new IllegalArgumentException("no netbeans_default_options line in netbeans.conf"));
    String value = line.group(1);
    String withoutAgent = AGENT_OPTION.matcher(value).replaceAll("").trim().replaceAll(" +", " ");
    String option = agentOption(agentJarPath);
    String newValue = withoutAgent.isEmpty() ? option : withoutAgent + " " + option;
    return conf.substring(0, line.start(1)) + newValue + conf.substring(line.end(1));
  }

  /**
   * The {@code netbeans_default_options} assignment the launcher uses: the conf is a shell script,
   * so the last one wins.
   */
  private static Optional<MatchResult> optionsLine(String conf) {
    return OPTIONS_LINE.matcher(conf).results().reduce((earlier, later) -> later);
  }

  /**
   * The option that starts the agent, as it goes into {@code netbeans_default_options}.
   *
   * @param agentJarPath the absolute path of the javac agent jar
   * @return the {@code -J-javaagent:} option, the path quoted if it has spaces
   */
  static String agentOption(String agentJarPath) {
    return "-J-javaagent:" + quoted(agentJarPath);
  }

  /**
   * NetBeans splits {@code netbeans_default_options} on spaces; a path with spaces (for example
   * macOS' {@code ~/Library/Application Support/...}) needs the escaped-double-quote form NetBeans
   * itself documents for such paths.
   */
  private static String quoted(String path) {
    return path.indexOf(' ') < 0 ? path : "\\\"" + path + "\\\"";
  }
}
