/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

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
  @ValueSource(strings = {"", "v1.0", "1..0", "1.0-", "latest", "1.0.0-SNAP SHOT"})
  void rejectsInvalidVersions(String text) {
    assertThat(Version.parse(text)).isEmpty();
  }
}
