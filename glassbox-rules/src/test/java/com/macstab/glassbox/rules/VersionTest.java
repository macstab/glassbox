/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class VersionTest {

  @ParameterizedTest(name = "{0} < {1}")
  @CsvSource({
    "1.9.0, 1.10.0",
    "2.0.0-SNAPSHOT, 2.0.0",
    "2.0.0-alpha, 2.0.0-alpha.1",
    "2.0.0-alpha.1, 2.0.0-alpha.beta",
    "2.0.0-beta.2, 2.0.0-beta.11",
    "2.0.0-rc.1, 2.0.0",
    "1.99, 2",
    "0.1.0, 0.1.1"
  })
  void ordersVersions(String lower, String higher) {
    Version a = Version.parse(lower).orElseThrow();
    Version b = Version.parse(higher).orElseThrow();

    assertThat(a).isLessThan(b);
    assertThat(b).isGreaterThan(a);
  }

  @ParameterizedTest
  @CsvSource({"2.0, 2.0.0", "2, 2.0.0.0", "1.0.0+build.7, 1.0.0"})
  void treatsMissingSegmentsAndBuildMetadataAsEqual(String left, String right) {
    Version a = Version.parse(left).orElseThrow();
    Version b = Version.parse(right).orElseThrow();

    assertThat(a).isEqualByComparingTo(b);
    assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
  }

  @ParameterizedTest
  @CsvSource({"2.0.0-01, 2.0.0-1", "2.0.0-0007, 2.0.0-7"})
  void treatsNumericPreReleasePartsWithLeadingZerosAsEqual(String left, String right) {
    Version a = Version.parse(left).orElseThrow();
    Version b = Version.parse(right).orElseThrow();

    assertThat(a).isEqualByComparingTo(b);
    assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "v1.0",
        "latest",
        "unspecified",
        ".1",
        "1..0",
        "1.0-",
        "2.0,1",
        "2.0.0-rc_1",
        "1.0.0-SNAP SHOT",
        "6.4.0.Final",
        "7_beta",
        "2.0.0-rc..1",
        "2.0.0-.1",
        "2.0.0-rc.",
        "1.0.0-.",
        "1.0.0+a..b",
        "1.0.0+.",
        "1.0.0-rc.1+.x"
      })
  void parseIsStrict(String text) {
    assertThat(Version.parse(text)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "v1.0", "latest", "unspecified", ".1"})
  void aProjectVersionWithoutLeadingNumbersIsRejected(String text) {
    assertThat(Version.parseProject(text)).isEmpty();
  }

  @ParameterizedTest(name = "{0} counts as {1}")
  @CsvSource({
    "6.4.0.Final, 6.4.0",
    "5.3.0.RELEASE, 5.3.0",
    "1.0.0.GA, 1.0.0",
    "1.2.3.4.Final, 1.2.3.4",
    "1.0.0-SNAP SHOT, 1.0.0",
    "1..0, 1",
    "1.0-, 1.0",
    "7_beta, 7",
    "6.4.0.RC1., 6.4.0",
    "6.4.0.RC1-, 6.4.0",
    "6.4.0.RC1a, 6.4.0",
    "6.4.0.RC1+x, 6.4.0"
  })
  void aProjectVersionWithAnUnknownQualifierIsCutAfterItsLeadingNumbers(
      String text, String counted) {
    Version version = Version.parseProject(text).orElseThrow();

    assertThat(version).isEqualByComparingTo(Version.parse(counted).orElseThrow());
    assertThat(version.isPreRelease()).isFalse();
  }

  @ParameterizedTest(name = "{0} is before 6.4.0")
  @ValueSource(
      strings = {
        "6.4.0.CR1",
        "6.4.0.M1",
        "6.4.0.Alpha1",
        "6.4.0.beta2",
        "6.4.0.RC2",
        "6.4.0.cr",
        "6.4.0.SNAPSHOT",
        "6.4.0.BUILD-SNAPSHOT",
        "6.4.0-M1",
        "6.4.0.M.1",
        "6.4.0.RC-2"
      })
  void aKnownPreReleaseMarkerCountsAsBeforeTheRelease(String text) {
    Version version = Version.parseProject(text).orElseThrow();

    assertThat(version.isPreRelease()).isTrue();
    assertThat(version).isLessThan(Version.parse("6.4.0").orElseThrow());
    assertThat(version).isGreaterThan(Version.parse("6.3.9").orElseThrow());
  }

  @Test
  void aSemVerPreReleaseStaysBelowItsRelease() {
    assertThat(Version.parseProject("6.4.0-SNAPSHOT").orElseThrow())
        .isLessThan(Version.parse("6.4.0").orElseThrow());
    assertThat(Version.parseProject("2.0.0-rc.1").orElseThrow())
        .isEqualByComparingTo(Version.parse("2.0.0-rc.1").orElseThrow());
  }

  @Test
  void aLongRunOfDigitsAfterAMarkerIsRejectedInLinearTime() {
    String adversarial = "1.0.0.M" + "9".repeat(50_000) + "x";

    assertTimeoutPreemptively(
        Duration.ofSeconds(2),
        () -> {
          Version version = Version.parseProject(adversarial).orElseThrow();
          assertThat(version.isPreRelease()).isFalse();
        });
  }

  @ParameterizedTest(name = "2.0.0-SNAPSHOT does not reach {0}")
  @ValueSource(strings = {"2.0.0-RC2", "2.0.0-rc2", "2.0.0-Rc.2"})
  void aSnapshotIsBelowAReleaseCandidateInAnyCase(String until) {
    Version snapshot = Version.parseProject("2.0.0-SNAPSHOT").orElseThrow();

    assertThat(snapshot.reaches(Version.parse(until).orElseThrow())).isFalse();
    assertThat(snapshot).isLessThan(Version.parse(until).orElseThrow());
    assertThat(Version.parse(until).orElseThrow()).isGreaterThan(snapshot);
  }

  @Test
  void preReleaseIdentifiersAreEqualWithoutRegardToCase() {
    Version upper = Version.parse("2.0.0-RC.Two").orElseThrow();
    Version lower = Version.parse("2.0.0-rc.two").orElseThrow();

    assertThat(upper).isEqualByComparingTo(lower).isEqualTo(lower).hasSameHashCodeAs(lower);
  }

  @Test
  void markersOrderAlphaBetaMilestoneReleaseCandidate() {
    List<Version> ordered =
        Stream.of("6.4.0.Alpha9", "6.4.0.Beta1", "6.4.0.M1", "6.4.0.RC1")
            .map(text -> Version.parseProject(text).orElseThrow())
            .toList();

    for (int i = 0; i + 1 < ordered.size(); i++) {
      assertThat(ordered.get(i)).isLessThan(ordered.get(i + 1));
    }
    assertThat(Version.parseProject("6.4.0.RC10").orElseThrow())
        .isGreaterThan(Version.parseProject("6.4.0.RC9").orElseThrow());
    assertThat(Version.parseProject("6.4.0.CR2").orElseThrow())
        .isEqualByComparingTo(Version.parseProject("6.4.0.RC2").orElseThrow())
        .hasSameHashCodeAs(Version.parseProject("6.4.0.RC2").orElseThrow());
    assertThat(Version.parseProject("6.4.0.RC3").orElseThrow())
        .hasSameHashCodeAs(Version.parse("6.4.0-rc.3").orElseThrow());
  }

  @ParameterizedTest(name = "{0} counts as the release 6.4.0")
  @ValueSource(
      strings = {
        "6.4.0-Final",
        "6.4.0-FINAL",
        "6.4.0-RELEASE",
        "6.4.0-release",
        "6.4.0-GA",
        "6.4.0-ga+build.5",
        "6.4.0.Final"
      })
  void finalReleaseAndGaCountAsTheReleaseInHyphenFormToo(String text) {
    Version version = Version.parseProject(text).orElseThrow();

    assertThat(version).isEqualByComparingTo(Version.parse("6.4.0").orElseThrow());
    assertThat(version.isPreRelease()).isFalse();
  }

  @Test
  void parseStaysStrictForFinalInHyphenForm() {
    assertThat(Version.parse("6.4.0-Final").orElseThrow().isPreRelease()).isTrue();
  }

  @ParameterizedTest(name = "project {0} does not reach until {1}")
  @CsvSource({
    "2.0.0-SNAPSHOT, 2.0.0-rc.1",
    "2.0.0-SNAPSHOT, 2.0.0-beta",
    "2.0.0-SNAPSHOT, 2.0.0-alpha",
    "2.0.0-SNAPSHOT, 2.0.0-pre",
    "2.0.0.BUILD-SNAPSHOT, 2.0.0-rc.1",
    "6.4.0.SNAPSHOT, 6.4.0-RC3",
    "6.4.0.RC2, 6.4.0-RC3",
    "6.4.0.RC2, 6.4.0-rc.3",
    "6.4.0.RC9, 6.4.0-RC10",
    "6.4.0-RC9, 6.4.0-RC10",
    "6.4.0.M1, 6.4.0-RC1",
    "6.4.0.Alpha3, 6.4.0-beta.1",
    "6.4.0.RC2, 6.4.0",
    "6.3.9, 6.4.0-rc.1",
    "6.4.0-rc.1.2, 6.4.0-rc.1.5",
    "6.4.0.RC2, 6.5.0-RC1",
    "6.4.RC1, 6.4.0-RC2"
  })
  void reachesIsFalseBelowUntil(String project, String until) {
    assertThat(Version.parseProject(project).orElseThrow().reaches(parseUntil(until))).isFalse();
  }

  @ParameterizedTest(name = "project {0} reaches until {1}")
  @CsvSource({
    "6.4.0.RC3, 6.4.0-RC3",
    "6.4.0.RC3, 6.4.0-rc.3",
    "6.4.0.CR3, 6.4.0-RC3",
    "6.4.0.RC10, 6.4.0-RC9",
    "6.4.0-RC10, 6.4.0-RC9",
    "6.4.0.Beta1, 6.4.0-alpha.7",
    "6.4.0.RC2, 6.4.0-beta",
    "6.4.0.RC2, 6.4.0-1",
    "6.4.0.RC2, 6.4.0-foo",
    "6.4.0-Final, 6.4.0-RC3",
    "6.4.0.Final, 6.4.0-RC3",
    "6.4.0.Final, 6.4.0",
    "6.4.0-Final, 6.4.0",
    "6.4.0, 6.4.0-rc.1",
    "2.0.0-rc.1, 2.0.0-rc.1",
    "6.4.0-rc.1.5, 6.4.0-rc.1.2",
    "6.4.0-rc.2, 6.4.0-rc.1.5",
    "6.4.0.RC2, 6.4-RC1"
  })
  void reachesIsTrueAtOrAboveUntil(String project, String until) {
    assertThat(Version.parseProject(project).orElseThrow().reaches(parseUntil(until))).isTrue();
  }

  private static Version parseUntil(String text) {
    return Version.parse(text).orElseThrow();
  }

  @Test
  void theOrderStaysTransitiveWhenStrictAndProjectVersionsMix() {
    Version a = Version.parse("6.4.0-RC10").orElseThrow();
    Version b = Version.parse("6.4.0-RC9").orElseThrow();
    Version c = Version.parseProject("6.4.0.RC9").orElseThrow();

    assertThat(a).isLessThan(b);
    assertThat(b.equals(c)).isEqualTo(b.compareTo(c) == 0);
    assertThat(c).isLessThan(a).isLessThan(b);
  }

  @Test
  void aSnapshotMarkerIsTheSemanticSnapshotPreRelease() {
    assertThat(Version.parseProject("6.4.0.SNAPSHOT").orElseThrow())
        .isEqualTo(Version.parse("6.4.0-SNAPSHOT").orElseThrow())
        .hasSameHashCodeAs(Version.parse("6.4.0-SNAPSHOT").orElseThrow());
    assertThat(Version.parseProject("6.4.0.BUILD-SNAPSHOT").orElseThrow())
        .isEqualTo(Version.parse("6.4.0-SNAPSHOT").orElseThrow());
  }

  @Test
  void aProjectVersionIsComparedAsPlainSemanticVersioning() {
    assertThat(Version.parseProject("2.0.0-SNAPSHOT").orElseThrow())
        .isLessThan(Version.parse("2.0.0-rc.1").orElseThrow());
    assertThat(Version.parseProject("6.4.0.CR2").orElseThrow())
        .isEqualTo(Version.parseProject("6.4.0.RC2").orElseThrow())
        .hasSameHashCodeAs(Version.parseProject("6.4.0.RC2").orElseThrow());
    assertThat(Version.parseProject("6.4.0.RC2").orElseThrow())
        .isEqualTo(Version.parse("6.4.0-rc.2").orElseThrow());
    assertThat(Version.parseProject("6.4.0-Final").orElseThrow())
        .isEqualTo(Version.parse("6.4.0").orElseThrow())
        .hasSameHashCodeAs(Version.parse("6.4.0").orElseThrow());
  }

  @ParameterizedTest
  @CsvSource({
    "6.4.0-rc.0000000000000000001, 6.4.0-rc.1",
    "6.4.0.RC0000000000000000001, 6.4.0-rc.1",
    "6.4.0.RC000000000000000000000000000000000001, 6.4.0-rc.1"
  })
  void leadingZerosOfAMarkerNumberDoNotChangeEqualityOrHashCode(String left, String right) {
    Version a = Version.parseProject(left).orElseThrow();
    Version b = Version.parse(right).orElseThrow();

    assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
    assertThat(a.reaches(Version.parse("6.4.0-rc.1").orElseThrow())).isTrue();
  }
}
