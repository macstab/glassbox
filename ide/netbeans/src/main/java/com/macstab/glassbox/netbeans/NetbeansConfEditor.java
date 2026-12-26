/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import java.util.Optional;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Edits the {@code netbeans_default_options} line of {@code etc/netbeans.conf}: inserts or replaces
 * the {@code -J-javaagent:} option that starts the GlassBox javac agent, without disturbing the
 * other options.
 */
public final class NetbeansConfEditor {

  // Only an assignment that starts its line: a commented-out one is not read by the launcher.
  private static final Pattern ASSIGNMENT =
      Pattern.compile("^[ \\t]*(?:export[ \\t]+)?netbeans_default_options=", Pattern.MULTILINE);
  // The value forms that can be rewritten safely: double-quoted, single-quoted, or unquoted made
  // of characters the shell does not treat specially (group 1, 2 and 3).
  private static final Pattern VALUE =
      Pattern.compile(
          "\"((?:[^\"\\\\]|\\\\.)*)\"|'([^']*)'|([\\w.:/=+,@%-]*)(?=\\s|$)", Pattern.MULTILINE);
  // Either form the launcher accepts: unquoted (no spaces) or double-quoted (NetBeans' own
  // documented way to put a path with spaces into netbeans_default_options; the backslash is there
  // when the value itself is double-quoted).
  private static final Pattern AGENT_OPTION =
      Pattern.compile(
          "[ ]*-J-javaagent:(?:\\\\?\"[^\"]*glassbox-javac-agent[^\"]*\\\\?\""
              + "|\\S*glassbox-javac-agent\\S*)[ ]*");

  // What the shell of the launcher reads as syntax: the quotes (the active one ends the value
  // early), substitutions, separators, redirections, globs, comments and line breaks.
  private static final Pattern SHELL_SYNTAX = Pattern.compile("[\"'`$;&|<>()*?!#\\[\\]{}\\r\\n]");

  private NetbeansConfEditor() {}

  /**
   * Tells whether the {@code netbeans_default_options} value already starts the agent.
   *
   * @param conf the content of {@code netbeans.conf}
   * @return {@code true} if an agent option is present
   */
  public static boolean hasAgent(String conf) {
    return optionsLine(conf).filter(line -> AGENT_OPTION.matcher(line.value()).find()).isPresent();
  }

  /**
   * Adds the agent option, replacing an earlier GlassBox agent option if there is one; every other
   * option stays untouched. Calling this again with the same path changes nothing.
   *
   * @param conf the content of {@code netbeans.conf}
   * @param agentJarPath the absolute path of the javac agent jar
   * @return the new content
   * @throws IllegalArgumentException if the conf does not assign {@code netbeans_default_options}
   * @throws IllegalStateException if the assignment the launcher uses is in a form that cannot be
   *     rewritten safely (a value built from other variables, say), or the path has a character
   *     that the launcher would read as shell syntax, such as a quote
   */
  public static String withAgent(String conf, String agentJarPath) {
    Line line =
        optionsLine(conf)
            .orElseThrow(() ->
                lastAssignment(conf).isPresent()
                    ? new IllegalStateException(
                        "netbeans_default_options is set in a form that cannot be edited safely")
                    : new IllegalArgumentException(
                        "no netbeans_default_options line in netbeans.conf"));
    if (SHELL_SYNTAX.matcher(agentJarPath).find()) {
      throw new IllegalStateException(
          "the agent path has a character the launcher would read as shell syntax: "
              + agentJarPath);
    }
    // Only the blanks next to a removed agent option are tidied; the others are the user's.
    String rest =
        AGENT_OPTION
            .matcher(line.value())
            .replaceAll(
                match -> match.start() == 0 || match.end() == line.value().length() ? "" : " ");
    String option = "-J-javaagent:" + quoted(agentJarPath, line.quote() != Quote.SINGLE);
    String newValue = rest.isBlank() ? option : rest.stripTrailing() + " " + option;
    // An unquoted value has no room for a path with spaces: it gets the quotes.
    return conf.substring(0, line.start())
        + (line.quote() == Quote.NONE ? "\"" + newValue + "\"" : newValue)
        + conf.substring(line.end());
  }

  /** How the value is written in the conf; the order is that of the groups of {@link #VALUE}. */
  private enum Quote {
    DOUBLE,
    SINGLE,
    NONE
  }

  /** The value of the assignment the launcher uses and where it sits, without its quotes. */
  private record Line(int start, int end, String value, Quote quote) {}

  /**
   * The last {@code netbeans_default_options} assignment: the conf is a shell script, so it is the
   * one the launcher uses.
   */
  private static Optional<MatchResult> lastAssignment(String conf) {
    return ASSIGNMENT.matcher(conf).results().reduce((earlier, later) -> later);
  }

  /** That assignment's value, unless it is in a form that cannot be rewritten safely. */
  private static Optional<Line> optionsLine(String conf) {
    return lastAssignment(conf)
        .flatMap(assignment -> {
          Matcher value = VALUE.matcher(conf).region(assignment.end(), conf.length());
          if (!value.lookingAt()) {
            return Optional.empty();
          }
          int group = value.group(1) != null ? 1 : value.group(2) != null ? 2 : 3;
          return Optional.of(
              new Line(
                  value.start(group),
                  value.end(group),
                  value.group(group),
                  Quote.values()[group - 1]));
        });
  }

  /**
   * The option that starts the agent, as it goes into a double-quoted {@code
   * netbeans_default_options}.
   *
   * @param agentJarPath the absolute path of the javac agent jar
   * @return the {@code -J-javaagent:} option, the path quoted if it has spaces
   */
  static String agentOption(String agentJarPath) {
    return "-J-javaagent:" + quoted(agentJarPath, true);
  }

  /**
   * NetBeans splits {@code netbeans_default_options} on spaces; a path with spaces (for example
   * macOS' {@code ~/Library/Application Support/...}) needs the double-quote form NetBeans itself
   * documents for such paths: escaped in a double-quoted value, plain in a single-quoted one.
   */
  private static String quoted(String path, boolean escaped) {
    if (path.indexOf(' ') < 0) {
      return path;
    }
    String quote = escaped ? "\\\"" : "\"";
    return quote + path + quote;
  }
}
