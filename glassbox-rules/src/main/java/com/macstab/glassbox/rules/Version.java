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
 * A project version compared with semantic-versioning rules, except for the position of {@code
 * SNAPSHOT} among the pre-release words.
 *
 * <p>Accepted form: numeric segments separated by dots, an optional pre-release after {@code -} and
 * optional build metadata after {@code +}, for example {@code 2.0}, {@code 2.0.0-SNAPSHOT} or
 * {@code 1.4.2-rc.1+build.7}. Missing segments count as zero, a pre-release is lower than the
 * release, build metadata is ignored. Pre-release identifiers are compared without regard to case:
 * numbers are lowest, then {@code SNAPSHOT}, then any other word, so {@code 2.0.0-SNAPSHOT} is
 * lower than {@code 2.0.0-alpha} and {@code 2.0.0-RC2} (unlike Maven and Gradle, which put a
 * snapshot above a release candidate). {@link #parse} accepts only this form; {@link #parseProject}
 * also reads the usual non-semantic project versions.
 *
 * <p>{@link #compareTo}, {@link #equals} and {@link #hashCode} are one total order, the one
 * described above, for every instance however it was parsed. Whether a project version has reached
 * an {@code until} is decided by {@link #reaches}, which reads release-stage markers by their stage
 * and number.
 */
public final class Version implements Comparable<Version> {

  private static final Pattern FORMAT =
      Pattern.compile(
          "(\\d+(?:\\.\\d+)*)(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?"
              + "(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?");

  private static final Pattern LEADING_NUMBERS = Pattern.compile("\\d+(?:\\.\\d+)*");

  private static final Pattern PRE_RELEASE_MARKER =
      Pattern.compile(
          "[.-]?(?:CR|M|ALPHA|BETA|RC|SNAPSHOT|BUILD-SNAPSHOT)", Pattern.CASE_INSENSITIVE);

  /** The names of the markers in release-stage order; {@code cr} counts as {@code rc}. */
  private static final List<String> MARKER_ORDER = List.of("alpha", "beta", "m", "rc", "snapshot");

  /** The rank of {@code snapshot}: a marker of this rank is no release stage. */
  private static final int SNAPSHOT_RANK = MARKER_ORDER.indexOf("snapshot");

  /** The most digits of a marker number that is read; more makes the qualifier unknown. */
  private static final int MAX_MARKER_DIGITS = 18;

  /**
   * A known pre-release marker: its place in {@link #MARKER_ORDER}, its number (0 if none) and how
   * many numbers follow the marker word.
   */
  private record Marker(int rank, long number, int numberCount) {

    /**
     * The marker as semantic-versioning identifiers; {@code snapshot} is {@code SNAPSHOT} without a
     * number.
     */
    List<String> identifiers() {
      return rank == SNAPSHOT_RANK
          ? List.of("SNAPSHOT")
          : List.of(MARKER_ORDER.get(rank), Long.toString(number));
    }
  }

  private final String text;
  private final List<Long> numbers;
  private final List<String> preRelease;
  private final Marker marker;

  private Version(String text, List<Long> numbers, List<String> preRelease, Marker marker) {
    this.text = text;
    this.numbers = numbers;
    this.preRelease = preRelease;
    this.marker = marker;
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
                pre == null ? null : markerOf(pre)));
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
   * <p>The result is ordered like any other version, by the order described above: a marker becomes
   * the pre-release {@code name.number} in lower case with {@code cr} as {@code rc} (for example
   * {@code 6.4.0.RC2} is {@code 6.4.0-rc.2}) and the number without leading zeros; {@code SNAPSHOT}
   * and {@code BUILD-SNAPSHOT} become {@code SNAPSHOT}, so {@code 6.4.0.SNAPSHOT} equals {@code
   * 6.4.0-SNAPSHOT}. The stage order of the markers is applied only by {@link #reaches}.
   *
   * @param text the version text
   * @return the version, or empty if the text does not start with a number
   */
  public static Optional<Version> parseProject(String text) {
    Optional<Version> strict = parse(text);
    if (strict.isPresent()) {
      return strict.map(Version::withoutReleaseWord);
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
                marker));
  }

  private Version withoutReleaseWord() {
    if (preRelease.size() == 1 && isReleaseWord(preRelease.get(0))) {
      return new Version(text, numbers, List.of(), null);
    }
    return this;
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
    int significant = 0;
    boolean seenDigit = false;
    boolean firstNumberDone = false;
    boolean inNumber = false;
    int numberCount = 0;
    for (int i = word.end(); i < qualifier.length(); i++) {
      char c = qualifier.charAt(i);
      if ((c == '.' || c == '-') && i + 1 < qualifier.length()) {
        firstNumberDone |= seenDigit;
        inNumber = false;
        c = qualifier.charAt(++i);
      }
      if (c < '0' || c > '9') {
        return null;
      }
      if (!inNumber) {
        numberCount++;
        inNumber = true;
      }
      seenDigit = true;
      if (!firstNumberDone && (significant > 0 || c != '0')) {
        if (++significant > MAX_MARKER_DIGITS) {
          return null;
        }
        number = number * 10 + (c - '0');
      }
    }
    return new Marker(rank, number, numberCount);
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

  /**
   * Whether this project version has reached {@code until}, that is whether it is not below it.
   * That is the order of {@link #compareTo}, except when both versions have the same numbers and
   * both pre-releases are release-stage markers ({@code alpha < beta < m < rc = cr}, any case, at
   * most one number, separated by {@code .} or {@code -}): then the stage decides and the same
   * stage is ordered by number, so {@code 6.4.0.RC9} is below {@code 6.4.0-RC10}. A {@code
   * SNAPSHOT}, a marker with more than one number ({@code rc.1.5}) or any other pre-release on
   * either side is compared by the order of {@link #compareTo}.
   *
   * @param until the {@code until} version
   * @return true if the project version is at or above {@code until}
   */
  public boolean reaches(Version until) {
    if (isReleaseStage() && until.isReleaseStage() && numbersEqual(until)) {
      return marker.rank() != until.marker.rank()
          ? marker.rank() > until.marker.rank()
          : marker.number() >= until.marker.number();
    }
    return compareTo(until) >= 0;
  }

  private boolean isReleaseStage() {
    return marker != null && marker.rank() < SNAPSHOT_RANK && marker.numberCount() <= 1;
  }

  private boolean numbersEqual(Version other) {
    int length = Math.max(numbers.size(), other.numbers.size());
    for (int i = 0; i < length; i++) {
      if ((i < numbers.size() ? numbers.get(i) : 0)
          != (i < other.numbers.size() ? other.numbers.get(i) : 0)) {
        return false;
      }
    }
    return true;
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
    boolean aSnapshot = a.equalsIgnoreCase("SNAPSHOT");
    boolean bSnapshot = b.equalsIgnoreCase("SNAPSHOT");
    if (aSnapshot != bSnapshot) {
      return aSnapshot ? -1 : 1;
    }
    return a.compareToIgnoreCase(b);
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
    // "1" collide like they compare equal, and a word by its lower case like it compares.
    int preReleaseHash = 1;
    for (String part : preRelease) {
      preReleaseHash = 31 * preReleaseHash + preReleasePartHashCode(part);
    }
    return 31 * trimmed.hashCode() + preReleaseHash;
  }

  private static int preReleasePartHashCode(String part) {
    return part.chars().allMatch(Character::isDigit)
        ? new BigInteger(part).hashCode()
        : part.toLowerCase(Locale.ROOT).hashCode();
  }

  @Override
  public String toString() {
    return text;
  }
}
