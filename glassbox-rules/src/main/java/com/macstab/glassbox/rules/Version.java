/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A project version compared with semantic-versioning rules.
 *
 * <p>Accepted form: numeric segments separated by dots, an optional pre-release after {@code -} and
 * optional build metadata after {@code +}, for example {@code 2.0}, {@code 2.0.0-SNAPSHOT} or
 * {@code 1.4.2-rc.1+build.7}. Missing segments count as zero, a pre-release is lower than the
 * release, build metadata is ignored. {@link #parse} accepts only this form; {@link #parseProject}
 * also reads the usual non-semantic project versions.
 */
public final class Version implements Comparable<Version> {

  private static final Pattern FORMAT =
      Pattern.compile("(\\d+(?:\\.\\d+)*)(?:-([0-9A-Za-z.-]+))?(?:\\+[0-9A-Za-z.-]+)?");

  private static final Pattern LEADING_NUMBERS = Pattern.compile("\\d+(?:\\.\\d+)*");

  private static final Pattern PRE_RELEASE_MARKER =
      Pattern.compile(
          "[.-]?(?:CR|M|ALPHA|BETA|RC|SNAPSHOT|BUILD-SNAPSHOT)", Pattern.CASE_INSENSITIVE);

  /** The single pre-release part of a version that a known marker made a pre-release. */
  private static final String MARKER_PRE_RELEASE = "marker";

  private final String text;
  private final List<Long> numbers;
  private final List<String> preRelease;

  private Version(String text, List<Long> numbers, List<String> preRelease) {
    this.text = text;
    this.numbers = numbers;
    this.preRelease = preRelease;
  }

  /**
   * Parses a version strictly: only the semantic-versioning form described above is accepted.
   *
   * @param text the version text
   * @return the version, or empty if the text is not a valid version
   */
  public static Optional<Version> parse(String text) {
    String trimmed = text.trim();
    Matcher matcher = FORMAT.matcher(trimmed);
    if (!matcher.matches()) {
      return Optional.empty();
    }
    String pre = matcher.group(2);
    return numbers(matcher.group(1))
        .map(numbers ->
            new Version(trimmed, numbers, pre == null ? List.of() : List.of(pre.split("\\."))));
  }

  /**
   * Parses the version of the project being built, which is often not semantic: a semantic version
   * is read as in {@link #parse}. Otherwise a known pre-release marker after the leading numbers
   * ({@code CR}, {@code M}, {@code Alpha}, {@code Beta}, {@code RC}, {@code SNAPSHOT}, {@code
   * BUILD-SNAPSHOT}, any case, optional number, separated by {@code .} or {@code -}) makes it a
   * pre-release, so {@code 6.4.0.CR1} is lower than {@code 6.4.0}. Any other qualifier, such as
   * {@code .Final}, {@code .RELEASE} or {@code .GA}, is cut and the version counts as the release.
   *
   * @param text the version text
   * @return the version, or empty if the text does not start with a number
   */
  public static Optional<Version> parseProject(String text) {
    Optional<Version> strict = parse(text);
    if (strict.isPresent()) {
      return strict;
    }
    String trimmed = text.trim();
    Matcher leading = LEADING_NUMBERS.matcher(trimmed);
    if (!leading.lookingAt()) {
      return Optional.empty();
    }
    boolean marked = isMarker(trimmed.substring(leading.end()));
    return numbers(leading.group())
        .map(numbers ->
            new Version(
                leading.group(), numbers, marked ? List.of(MARKER_PRE_RELEASE) : List.of()));
  }

  /**
   * Whether the qualifier is a known marker followed by any run of numbers, each optionally
   * separated by {@code .} or {@code -}. The run is checked by hand: a regex repetition recurses
   * once per character in {@code java.util.regex} and overflows the stack on a long input.
   */
  private static boolean isMarker(String qualifier) {
    Matcher marker = PRE_RELEASE_MARKER.matcher(qualifier);
    if (!marker.lookingAt()) {
      return false;
    }
    for (int i = marker.end(); i < qualifier.length(); i++) {
      char c = qualifier.charAt(i);
      if ((c == '.' || c == '-') && i + 1 < qualifier.length()) {
        c = qualifier.charAt(++i);
      }
      if (c < '0' || c > '9') {
        return false;
      }
    }
    return true;
  }

  private static Optional<List<Long>> numbers(String dotted) {
    List<Long> numbers = new ArrayList<>();
    for (String segment : dotted.split("\\.")) {
      try {
        numbers.add(Long.parseLong(segment));
      } catch (NumberFormatException e) {
        return Optional.empty();
      }
    }
    return Optional.of(List.copyOf(numbers));
  }

  /** The numeric segments, at least one. */
  List<Long> numbers() {
    return numbers;
  }

  /** Whether this is a pre-release such as {@code 1.2.0-SNAPSHOT}. */
  boolean isPreRelease() {
    return !preRelease.isEmpty();
  }

  @Override
  public int compareTo(Version other) {
    int length = Math.max(numbers.size(), other.numbers.size());
    for (int i = 0; i < length; i++) {
      long a = i < numbers.size() ? numbers.get(i) : 0;
      long b = i < other.numbers.size() ? other.numbers.get(i) : 0;
      if (a != b) {
        return Long.compare(a, b);
      }
    }
    if (preRelease.isEmpty() || other.preRelease.isEmpty()) {
      return Boolean.compare(preRelease.isEmpty(), other.preRelease.isEmpty());
    }
    int common = Math.min(preRelease.size(), other.preRelease.size());
    for (int i = 0; i < common; i++) {
      int result = comparePreRelease(preRelease.get(i), other.preRelease.get(i));
      if (result != 0) {
        return result;
      }
    }
    return Integer.compare(preRelease.size(), other.preRelease.size());
  }

  private static int comparePreRelease(String a, String b) {
    boolean aNumeric = a.chars().allMatch(Character::isDigit);
    boolean bNumeric = b.chars().allMatch(Character::isDigit);
    if (aNumeric && bNumeric) {
      return new BigInteger(a).compareTo(new BigInteger(b));
    }
    if (aNumeric != bNumeric) {
      return aNumeric ? -1 : 1;
    }
    return a.compareTo(b);
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof Version that && compareTo(that) == 0;
  }

  @Override
  public int hashCode() {
    List<Long> trimmed = new ArrayList<>(numbers);
    while (!trimmed.isEmpty() && trimmed.get(trimmed.size() - 1) == 0) {
      trimmed.remove(trimmed.size() - 1);
    }
    // Consistent with comparePreRelease: a numeric part hashes by its numeric value, so "01" and
    // "1" collide like they compare equal.
    int preReleaseHash = 1;
    for (String part : preRelease) {
      preReleaseHash = 31 * preReleaseHash + preReleasePartHashCode(part);
    }
    return 31 * trimmed.hashCode() + preReleaseHash;
  }

  private static int preReleasePartHashCode(String part) {
    return part.chars().allMatch(Character::isDigit)
        ? new BigInteger(part).hashCode()
        : part.hashCode();
  }

  @Override
  public String toString() {
    return text;
  }
}
