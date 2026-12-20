/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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

  /** The names of the markers in Maven's order; {@code cr} counts as {@code rc}. */
  private static final List<String> MARKER_ORDER = List.of("alpha", "beta", "m", "rc", "snapshot");

  /** The most digits of a marker number that is read; more makes the qualifier unknown. */
  private static final int MAX_MARKER_DIGITS = 18;

  /** A known pre-release marker: its place in {@link #MARKER_ORDER} and its number (0 if none). */
  private record Marker(int rank, long number) {

    /** The marker as semantic-versioning identifiers, for a comparison with an unknown one. */
    List<String> identifiers() {
      return List.of(MARKER_ORDER.get(rank), Long.toString(number));
    }
  }

  private final String text;
  private final List<Long> numbers;
  private final List<String> preRelease;
  private final Marker marker;
  private final boolean project;

  private Version(
      String text, List<Long> numbers, List<String> preRelease, Marker marker, boolean project) {
    this.text = text;
    this.numbers = numbers;
    this.preRelease = preRelease;
    this.marker = marker;
    this.project = project;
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
            new Version(
                trimmed,
                numbers,
                pre == null ? List.of() : List.of(pre.split("\\.")),
                pre == null ? null : markerOf(pre),
                false));
  }

  /**
   * Parses the version of the project being built, which is often not semantic: a semantic version
   * is read as in {@link #parse}. Otherwise a known pre-release marker after the leading numbers
   * ({@code CR}, {@code M}, {@code Alpha}, {@code Beta}, {@code RC}, {@code SNAPSHOT}, {@code
   * BUILD-SNAPSHOT}, any case, optional number, separated by {@code .} or {@code -}) makes it a
   * pre-release, so {@code 6.4.0.CR1} is lower than {@code 6.4.0}. Any other qualifier, such as
   * {@code .Final}, {@code .RELEASE} or {@code .GA}, is cut and the version counts as the release;
   * the same three words as the only pre-release part of a semantic version ({@code 6.4.0-Final})
   * also count as the release.
   *
   * <p>A marker keeps its name and number. Compared with another marker, the same marker is ordered
   * by number ({@code RC9 < RC10}) and different markers by {@code alpha < beta < m < rc = cr <
   * snapshot}, as Maven orders them. The other version may be a semantic one whose pre-release is a
   * marker as well ({@code 6.4.0-RC3}, {@code 6.4.0-rc.3}); it is read the same way. Compared with
   * any other pre-release the marker is {@code name.number}, for example {@code rc.2}, by the
   * semantic-versioning rules. Two semantic versions are always compared by those rules, whatever
   * their pre-release.
   *
   * @param text the version text
   * @return the version, or empty if the text does not start with a number
   */
  public static Optional<Version> parseProject(String text) {
    Optional<Version> strict = parse(text);
    if (strict.isPresent()) {
      return strict.map(Version::asProject);
    }
    String trimmed = text.trim();
    Matcher leading = LEADING_NUMBERS.matcher(trimmed);
    if (!leading.lookingAt()) {
      return Optional.empty();
    }
    Marker marker = markerOf(trimmed.substring(leading.end()));
    return numbers(leading.group())
        .map(numbers ->
            new Version(
                leading.group(),
                numbers,
                marker == null ? List.of() : marker.identifiers(),
                marker,
                true));
  }

  private Version asProject() {
    if (preRelease.size() == 1 && isReleaseWord(preRelease.get(0))) {
      return new Version(text, numbers, List.of(), null, true);
    }
    return new Version(
        text, numbers, marker == null ? preRelease : marker.identifiers(), marker, true);
  }

  private static boolean isReleaseWord(String word) {
    return word.equalsIgnoreCase("final")
        || word.equalsIgnoreCase("release")
        || word.equalsIgnoreCase("ga");
  }

  /**
   * The marker the qualifier is: a known marker word followed by any run of numbers, each
   * optionally separated by {@code .} or {@code -}; the first number is the marker's number. The
   * run is checked by hand: a regex repetition recurses once per character in {@code
   * java.util.regex} and overflows the stack on a long input.
   *
   * @return the marker, or null if the qualifier is not one
   */
  private static Marker markerOf(String qualifier) {
    Matcher word = PRE_RELEASE_MARKER.matcher(qualifier);
    if (!word.lookingAt()) {
      return null;
    }
    String name = word.group().replaceFirst("^[.-]", "").toLowerCase(Locale.ROOT);
    int rank =
        MARKER_ORDER.indexOf(
            switch (name) {
              case "cr" -> "rc";
              case "build-snapshot" -> "snapshot";
              default -> name;
            });
    long number = 0;
    int digits = 0;
    boolean firstNumberDone = false;
    for (int i = word.end(); i < qualifier.length(); i++) {
      char c = qualifier.charAt(i);
      if ((c == '.' || c == '-') && i + 1 < qualifier.length()) {
        firstNumberDone |= digits > 0;
        c = qualifier.charAt(++i);
      }
      if (c < '0' || c > '9') {
        return null;
      }
      if (!firstNumberDone) {
        if (++digits > MAX_MARKER_DIGITS) {
          return null;
        }
        number = number * 10 + (c - '0');
      }
    }
    return new Marker(rank, number);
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
    if ((project || other.project) && marker != null && other.marker != null) {
      return marker.rank() != other.marker.rank()
          ? Integer.compare(marker.rank(), other.marker.rank())
          : Long.compare(marker.number(), other.marker.number());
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
    // A marker hashes by rank and number: it can compare equal to a differently written marker.
    int preReleaseHash = marker != null ? marker.hashCode() : 1;
    for (String part : marker != null ? List.<String>of() : preRelease) {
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
