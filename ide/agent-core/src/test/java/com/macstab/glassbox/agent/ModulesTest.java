/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Which module a type belongs to: the build opens a {@code @GlassBox} member for its own tests. */
class ModulesTest {

  private static final String CALC = "com.acme.Calc";

  @TempDir Path dir;

  private Path touch(String path) throws IOException {
    Path file = dir.resolve(path);
    Files.createDirectories(file.getParent());
    return Files.writeString(file, "");
  }

  @Test
  void aTypeOfTheSameProjectBelongsToItsModuleAsSourceAsClassFileAndAsJar() throws Exception {
    touch("checkout/pom.xml");
    Path test = touch("checkout/tests/com/shop/CalcTest.java");

    assertThat(Modules.declares(test, touch("checkout/source/com/acme/Calc.java"), CALC)).isTrue();
    assertThat(Modules.declares(test, touch("checkout/target/classes/com/acme/Calc.class"), CALC))
        .isTrue();
    assertThat(Modules.declares(test, touch("checkout/target/checkout.jar"), CALC)).isTrue();
  }

  @Test
  void aTypeOfAnotherProjectOrOfAProjectNestedInItBelongsToAnotherModule() throws Exception {
    touch("settings.gradle.kts");
    touch("pricing/build.gradle.kts");
    Path test = touch("src/test/java/com/shop/RootTest.java");

    assertThat(
            Modules.declares(
                test, touch("pricing/build/classes/java/main/com/acme/Calc.class"), CALC))
        .isFalse();
    assertThat(Modules.declares(test, null, CALC)).isFalse();
  }

  @Test
  void theSourceSetsOfTheProjectDecideForATypeReadFromElsewhere() throws Exception {
    // NetBeans reads the classes of the project's other source roots from a cache of its own.
    Path test = touch("checkout/src/test/java/com/shop/CalcTest.java");
    touch("checkout/src/main/java/com/acme/Calc.java");
    touch("checkout/src/main/resources/com/acme/Other.java");
    Path cached = touch("cache/index/s1/java/15/classes/com/acme/Calc.sig");

    assertThat(Modules.declares(test, cached, CALC)).isTrue();
    assertThat(Modules.declares(test, null, CALC)).isTrue();
    assertThat(Modules.declares(test, cached, "com.acme.Other")).isFalse();
  }

  @Test
  void aFileThatDoesNotExistBelongsToTheProjectAboveIt() throws Exception {
    // A workspace path resolved on the disk, below a directory without symbolic links or with.
    touch("checkout/build.gradle");
    Path test = touch("checkout/src/test/java/com/shop/CalcTest.java");

    assertThat(Modules.declares(test, dir.resolve("checkout/bin/main/com/acme/Calc.class"), CALC))
        .isTrue();
    assertThat(
            Modules.declares(
                test, dir.toRealPath().resolve("checkout/bin/main/com/acme/Calc.class"), CALC))
        .isTrue();
  }

  @Test
  void anAccessingFileOutsideEveryProjectIsLeftOpen() {
    Path root = dir.getRoot();

    assertThat(Modules.declares(root, null, CALC)).isTrue();
    assertThat(Modules.declares(root.resolve("Probe.java"), null, CALC)).isTrue();
  }

  @Test
  void anUnreadableSourceDirectoryHasNoSourceSets() throws Exception {
    touch("checkout/pom.xml");
    touch("checkout/src/main/java/com/acme/Calc.java");
    Path test = touch("checkout/tests/CalcTest.java");
    Path src = dir.resolve("checkout/src");
    assumeTrue(Files.getFileStore(src).supportsFileAttributeView("posix"));
    Files.setPosixFilePermissions(src, PosixFilePermissions.fromString("---------"));
    try {
      assumeTrue(!Files.isReadable(src), "running as a user who reads everything");

      assertThat(Modules.declares(test, null, CALC)).isFalse();
    } finally {
      Files.setPosixFilePermissions(src, PosixFilePermissions.fromString("rwx------"));
    }
  }

  @Test
  void aProjectFoundIsReusedForAWhileAndThenLookedUpAgain() throws Exception {
    touch("pom.xml");
    touch("src/main/java/com/acme/Calc.java");
    Path test = touch("checkout/tests/com/shop/CalcTest.java");
    assertThat(Modules.declares(test, null, CALC)).isTrue();
    touch("checkout/pom.xml");

    boolean reused = Modules.declares(test, null, CALC);
    Thread.sleep(2_100);

    assertThat(reused).isTrue();
    assertThat(Modules.declares(test, null, CALC)).isFalse();
  }

  @Test
  void theCacheKeepsAtMostTwoThousandDirectories() throws Exception {
    for (int i = 0; i <= 2_000; i++) {
      Modules.declares(dir.resolve("p" + i + "/X.java"), null, CALC);
    }
    Field field = Modules.class.getDeclaredField("PROJECTS");
    field.setAccessible(true);

    assertThat((Map<?, ?>) field.get(null)).hasSize(2_000);
  }
}
