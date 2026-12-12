/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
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

  /** The numeric core of a version: major, optional minor and patch. */
  private static final Pattern CORE = Pattern.compile("(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?");

  /**
   * The risk constants of {@code @GlassBoxAudit}, in rising order: the choices when it is added.
   */
  public static final List<String> RISKS = List.of("UNRATED", "LOW", "MEDIUM", "HIGH", "CRITICAL");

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
   * The source text of a new {@code @GlassBox}, the same in every IDE. The reason is always an
   * empty placeholder for the author to fill (the build rejects a blank one); the IDE never invents
   * it. Attributes in source order: {@code value}, {@code testClasses}, {@code until}, {@code
   * accept}; a lone {@code value} takes the short form, {@code @GlassBox("")}.
   *
   * @param typeName how the annotation type is written, for example {@code GlassBox}; the {@code
   *     accept} constants are qualified the same way
   * @param testClass the pattern for {@code testClasses}, or {@code null} for no restriction
   * @param policy the project's policy
   * @param conflicts the conflicts to accept with {@code accept}; the IDEs pass only {@link
   *     ConflictKind#FRAMEWORK}, the one they detect for certain
   * @return the annotation's source text
   */
  public static String glassBox(
      String typeName, @Nullable String testClass, Policy policy, Set<ConflictKind> conflicts) {
    List<String> attributes = new ArrayList<>();
    attributes.add("value = \"\"");
    if (testClass != null) {
      attributes.add("testClasses = " + GlassBoxForSource.literal(testClass));
    }
    if (policy.requires("until")) {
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
    if (attributes.size() == 1) {
      // Only the reason: the short form, as everywhere in the code.
      attributes.set(0, "\"\"");
    }
    return "@" + typeName + "(" + String.join(", ", attributes) + ")";
  }

  /**
   * The source text of an optional {@code @GlassBoxAudit} the author adds on an opened element: the
   * lowest risk to raise from and an empty ticket placeholder. Never added automatically.
   *
   * @param typeName how the annotation type is written, for example {@code GlassBoxAudit}; the risk
   *     constant is qualified the same way
   * @return the annotation's source text
   */
  public static String audit(String typeName) {
    return "@" + typeName + "(risk = " + typeName + "." + RISKS.get(1) + ", ticket = \"\")";
  }

  /**
   * The versions offered for {@code until}: the release of the project's pre-release version (for
   * {@code 1.2.0-SNAPSHOT} that is {@code 1.2.0}, the version the opening expires with), the next
   * minor and the next major. A release version is expired against itself (the build closes an
   * opening once the project version reaches {@code until}), so it offers only the later two.
   *
   * @param projectVersion the project's version, empty or unparseable if unknown
   * @return the versions in ascending order, empty if the project version is unknown
   */
  public static List<String> untilVersions(String projectVersion) {
    String text = projectVersion.trim();
    Matcher matcher = CORE.matcher(text);
    if (Version.parse(text).isEmpty() || !matcher.lookingAt()) {
      return List.of();
    }
    long major = Long.parseLong(matcher.group(1));
    long minor = matcher.group(2) == null ? 0 : Long.parseLong(matcher.group(2));
    String patch = matcher.group(3) == null ? "0" : matcher.group(3);
    List<String> versions = new ArrayList<>();
    if (text.contains("-")) {
      versions.add(major + "." + minor + "." + patch);
    }
    versions.add(major + "." + (minor + 1) + ".0");
    versions.add((major + 1) + ".0.0");
    return List.copyOf(versions);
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
