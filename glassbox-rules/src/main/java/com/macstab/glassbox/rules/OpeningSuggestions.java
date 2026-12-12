/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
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

  /**
   * The risk constants of {@code @GlassBoxAudit}, in rising order: the choices when it is added.
   */
  public static final List<String> RISKS = List.of("UNRATED", "LOW", "MEDIUM", "HIGH", "CRITICAL");

  private OpeningSuggestions() {}

  /**
   * The attributes a {@code @GlassBox} must carry non-blank, in source order: always {@code value},
   * the reason (GB0112, or GB0110 if it accepts a conflict), and {@code until} if the policy
   * requires it (GB0112). The IDEs insert the missing ones as empty placeholders for the author to
   * fill; they never invent a reason. For {@code @GlassBoxFor}, which the policy's {@code
   * requiredAttributes} do not apply to, see {@link #requiredAttributesForGlassBoxFor}.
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
   * The attributes a {@code @GlassBoxFor} must carry non-blank: only its reason, named {@code
   * value} here as in {@link #requiredAttributes}, whose placeholder is the attribute {@code
   * reason}. The policy's {@code requiredAttributes} (and so {@code until}) apply to
   * {@code @GlassBox} only: {@code @GlassBoxFor} has no {@code until} and is not checked for it.
   *
   * @return the attribute names
   */
  public static List<String> requiredAttributesForGlassBoxFor() {
    return List.of("value");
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
   * opening once the project version reaches {@code until}), so it offers only the later two. No
   * version at or below the project version is offered.
   *
   * @param projectVersion the project's version, empty or unparseable if unknown
   * @return the versions in ascending order, empty if the project version is unknown
   */
  public static List<String> untilVersions(String projectVersion) {
    Optional<Version> parsed = Version.parse(projectVersion);
    if (parsed.isEmpty()) {
      return List.of();
    }
    Version project = parsed.get();
    List<Long> numbers = project.numbers();
    long major = numbers.get(0);
    long minor = numbers.size() > 1 ? numbers.get(1) : 0;
    List<String> candidates = new ArrayList<>();
    if (project.isPreRelease()) {
      List<String> release = new ArrayList<>();
      numbers.forEach(number -> release.add(String.valueOf(number)));
      while (release.size() < 3) {
        release.add("0");
      }
      candidates.add(String.join(".", release));
    }
    candidates.add(major + "." + (minor + 1) + ".0");
    candidates.add((major + 1) + ".0.0");
    return candidates.stream()
        .filter(candidate -> Version.parse(candidate).orElseThrow().compareTo(project) > 0)
        .toList();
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
