/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** How the agent recognizes test code by its path, {@link JdtAccess#isTestCode}. */
class JdtAccessTest {

  @Test
  void matchesTheGradleAndMavenSourceSetLayout() {
    assertThat(JdtAccess.isTestCode("/repo/src/test/java/com/acme/FooTest.java")).isTrue();
    assertThat(JdtAccess.isTestCode("/repo/src/test/kotlin/com/acme/FooTest.kt")).isTrue();
    assertThat(JdtAccess.isTestCode("/repo/src/integrationTest/java/com/acme/FooIT.java")).isTrue();
  }

  @Test
  void keepsMainCodeOfTheGradleAndMavenLayout() {
    assertThat(JdtAccess.isTestCode("/repo/src/main/java/com/acme/Foo.java")).isFalse();
    assertThat(JdtAccess.isTestCode("/repo/src/main/kotlin/com/acme/Foo.kt")).isFalse();
  }

  @Test
  void aSegmentAfterSrcWithoutALanguageFolderIsNotTestCodeOnItsOwn() {
    // The Eclipse default layout (one source folder named "src", no source-set segment).
    assertThat(JdtAccess.isTestCode("/proj/src/com/acme/Foo.java")).isFalse();
  }

  @Test
  void aSrcSegmentInsideTheMainSourceSetIsNotMistakenForOne() {
    assertThat(JdtAccess.isTestCode("/repo/src/main/java/com/acme/src/util/Foo.java")).isFalse();
  }
}
