/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The wording and heuristics of suggesting how to open an element for tests: the same reason, risk
 * guess and fix labels in the Eclipse, VS Code, IntelliJ and NetBeans plugins, which each walk
 * their own PSI, DOM or {@code javax.lang.model} to find the element, but agree on what to say
 * about it.
 */
public final class OpeningSuggestions {

  /** Names of secrets: a member named like this is a suggested risk {@code HIGH} to open. */
  private static final Pattern SECRET =
      Pattern.compile(
          "(?i).*(password|passwd|passphrase|secret|token|credential|apikey|api_key|privatekey|private_key).*");

  private OpeningSuggestions() {}

  /**
   * The first reason a new declaration gets: which test needs the access. The author refines it.
   *
   * @param testClass the simple name of the test class
   * @return the reason, for a {@code value} or {@code reason} attribute
   */
  public static String usedDirectlyBy(String testClass) {
    return "used directly by " + testClass;
  }

  /**
   * The attributes a declaration must carry non-blank, in source order: {@code value} if it accepts
   * a conflict (GB0110) or the policy requires a reason, {@code until} if the policy requires it
   * (GB0112). The IDEs insert the missing ones as empty placeholders for the author to fill; they
   * never invent a reason. On {@code @GlassBoxFor}, {@code value} is its {@code reason}.
   *
   * @param policy the project's policy
   * @param accepts whether the declaration accepts a conflict
   * @return the attribute names
   */
  public static List<String> requiredAttributes(Policy policy, boolean accepts) {
    List<String> attributes = new ArrayList<>();
    if (accepts || policy.requires("value")) {
      attributes.add("value");
    }
    if (policy.requires("until")) {
      attributes.add("until");
    }
    return List.copyOf(attributes);
  }

  /**
   * Whether a name looks like a secret, a suggested risk {@code HIGH} to open. A {@code char[]}
   * field is a secret too, but its type is platform-specific (PSI, the Eclipse DOM, …), so that
   * half of the heuristic stays with the caller.
   *
   * @param name a member's name
   * @return {@code true} for a suggested risk {@code HIGH}
   */
  public static boolean looksSecret(String name) {
    return SECRET.matcher(name).matches();
  }

  /**
   * A pattern that matches exactly this name, the same way {@link GlassBoxForSource#exactly}
   * escapes an attribute's own value.
   *
   * @param name a member or type name
   * @return the pattern
   */
  public static String regex(String name) {
    return GlassBoxForSource.exactly(name);
  }

  /**
   * The label of the fix that opens a member of the main code with {@code @GlassBox}, for every
   * test.
   *
   * @param name the quoted, described element, for example {@code 'Calc.state'}
   * @return the label
   */
  public static String openForTests(String name) {
    return "Open " + name + " for tests with @GlassBox";
  }

  /**
   * The label of the fix that opens a member of the main code with {@code @GlassBox}, restricted to
   * one test class.
   *
   * @param name the quoted, described element
   * @param testClass the simple name of the test class
   * @return the label
   */
  public static String openOnlyForTest(String name, String testClass) {
    return "Open " + name + " only for " + testClass + " with @GlassBox";
  }

  /**
   * The label of the fix that opens a library member with {@code @GlassBoxFor} on the test class.
   *
   * @param name the quoted, described element
   * @return the label
   */
  public static String openForThisTestClass(String name) {
    return "Open " + name + " for this test class with @GlassBoxFor";
  }
}
