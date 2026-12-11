/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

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
   * The attributes a declaration must carry non-blank, in source order: always {@code value}, the
   * reason (GB0112, or GB0110 if it accepts a conflict), and {@code until} if the policy requires
   * it (GB0112). The IDEs insert the missing ones as empty placeholders for the author to fill;
   * they never invent a reason. On {@code @GlassBoxFor}, {@code value} is its {@code reason}.
   *
   * @param policy the project's policy
   * @param accepts whether the declaration accepts a conflict; no longer changes the result, since
   *     the reason is always required, and kept so the IDE plugins compile unchanged
   * @return the attribute names
   */
  public static List<String> requiredAttributes(Policy policy, boolean accepts) {
    List<String> attributes = new ArrayList<>(List.of("value"));
    if (policy.requires("until")) {
      attributes.add("until");
    }
    return List.copyOf(attributes);
  }

  /**
   * The source text of a new {@code @GlassBox}, the same in every IDE: what the opening needs to
   * pass the build right away. A required reason (for an accepted conflict or by the policy) and a
   * required {@code until} are empty placeholders the author has to fill; the IDE never invents a
   * reason. Attributes in source order: {@code value}, {@code testClasses}, {@code until}, {@code
   * accept}; a lone {@code value} takes the short form.
   *
   * @param typeName how the annotation type is written, for example {@code GlassBox}; the {@code
   *     accept} constants are qualified the same way
   * @param testClass the pattern for {@code testClasses}, or {@code null} for no restriction
   * @param policy the project's policy
   * @param conflicts the conflicts the opening causes, accepted with {@code accept}
   * @return the annotation's source text
   */
  public static String glassBox(
      String typeName, @Nullable String testClass, Policy policy, Set<ConflictKind> conflicts) {
    List<String> required = requiredAttributes(policy, !conflicts.isEmpty());
    List<String> attributes = new ArrayList<>();
    if (required.contains("value")) {
      attributes.add("value = \"\"");
    }
    if (testClass != null) {
      attributes.add("testClasses = " + GlassBoxForSource.literal(testClass));
    }
    if (required.contains("until")) {
      attributes.add("until = \"\"");
    }
    Set<ConflictKind> ordered = EnumSet.noneOf(ConflictKind.class);
    ordered.addAll(conflicts);
    List<String> accepted = new ArrayList<>();
    for (ConflictKind conflict : ordered) {
      accepted.add(typeName + "." + conflict.name());
    }
    if (!accepted.isEmpty()) {
      attributes.add(
          "accept = "
              + (accepted.size() == 1 ? accepted.get(0) : "{" + String.join(", ", accepted) + "}"));
    }
    if (attributes.size() == 1 && attributes.get(0).startsWith("value = ")) {
      // Only the required value: the short form, as everywhere in the code.
      attributes.set(0, attributes.get(0).substring("value = ".length()));
    }
    return "@" + typeName + (attributes.isEmpty() ? "" : "(" + String.join(", ", attributes) + ")");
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
