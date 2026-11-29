/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Edits the {@code netbeans_default_options} line of {@code etc/netbeans.conf}: inserts or replaces
 * the {@code -J-javaagent:} option that starts the GlassBox javac agent, without disturbing the
 * other options.
 */
public final class NetbeansConfEditor {

  private static final Pattern OPTIONS_LINE =
      Pattern.compile("netbeans_default_options\\s*=\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
  private static final Pattern AGENT_OPTION =
      Pattern.compile("-J-javaagent:\\S*glassbox-javac-agent\\S*");

  private NetbeansConfEditor() {}

  /**
   * Tells whether the {@code netbeans_default_options} value already starts the agent.
   *
   * @param conf the content of {@code netbeans.conf}
   * @return {@code true} if an agent option is present
   */
  public static boolean hasAgent(String conf) {
    Matcher line = OPTIONS_LINE.matcher(conf);
    return line.find() && AGENT_OPTION.matcher(line.group(1)).find();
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
    Matcher line = OPTIONS_LINE.matcher(conf);
    if (!line.find()) {
      throw new IllegalArgumentException("no netbeans_default_options line in netbeans.conf");
    }
    String value = line.group(1);
    String withoutAgent = AGENT_OPTION.matcher(value).replaceAll("").trim().replaceAll(" +", " ");
    String option = "-J-javaagent:" + agentJarPath;
    String newValue = withoutAgent.isEmpty() ? option : withoutAgent + " " + option;
    return conf.substring(0, line.start(1)) + newValue + conf.substring(line.end(1));
  }
}
