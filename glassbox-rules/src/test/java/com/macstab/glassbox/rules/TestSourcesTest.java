/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class TestSourcesTest {

  @Test
  void theBuildsTestRootsDecideWhenTheyAreKnown() {
    List<String> roots = List.of("/p/src/test/java", "/p/src/integrationTest/java/");
    assertThat(TestSources.isTest("/p/src/test/java/a/ATest.java", roots)).isTrue();
    assertThat(TestSources.isTest("/p/src/integrationTest/java/a/AIT.java", roots)).isTrue();
    // A source set the build does not treat as tests is main code, whatever its name.
    assertThat(TestSources.isTest("/p/src/testFixtures/java/a/Fixture.java", roots)).isFalse();
    assertThat(TestSources.isTest("/p/src/main/java/a/A.java", roots)).isFalse();
    // A prefix of a directory name is not the directory.
    assertThat(TestSources.isTest("/p/src/test/javax/a/A.java", roots)).isFalse();
  }

  @Test
  void withoutRootsTheGradleAndMavenLayoutDecides() {
    assertThat(TestSources.isTest("/p/src/test/java/a/ATest.java", List.of())).isTrue();
    assertThat(TestSources.isTest("/p/src/it/kotlin/a/AIT.kt", List.of())).isTrue();
    assertThat(TestSources.isTest("/p/src/main/java/a/A.java", List.of())).isFalse();
    // Eclipse's default layout and a package named "src" are main code.
    assertThat(TestSources.isTest("/p/src/com/acme/A.java", List.of())).isFalse();
    assertThat(TestSources.isTest("/p/src/main/java/com/src/util/A.java", List.of())).isFalse();
  }

  @Test
  void windowsPathsMatchWithEitherSeparatorAndCase() {
    List<String> roots =
        Policy.builder()
            .testSourceRoots(List.of("C:\\p\\src\\test\\java"))
            .build()
            .testSourceRoots();
    assertThat(roots).containsExactly("C:/p/src/test/java");
    assertThat(TestSources.isTest("c:\\p\\src\\test\\java\\a\\ATest.java", roots)).isTrue();
  }

  @Test
  void theRootsTravelInPolicyJson() {
    Policy policy = Policy.builder().testSourceRoots(List.of("/p/src/test/java")).build();
    assertThat(PolicyJson.read(PolicyJson.write(policy)).testSourceRoots())
        .containsExactly("/p/src/test/java");
    assertThat(PolicyJson.read("{}").testSourceRoots()).isEmpty();
  }
}
