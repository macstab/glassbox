/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static com.macstab.glassbox.gradle.FixtureProject.CURRENT_GRADLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.gradle.testkit.runner.BuildResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A Jar task that replaces the disabled {@code jar} at the same path, as the Shadow plugin does,
 * rewrites the project's own classes (relocated references). It is a regular archive then: a class
 * it rewrote without widening access passes, one that grants more access than the compiler output
 * fails.
 */
class ReplacedMainJarFunctionalTest {

  private static final int ACC_PUBLIC = 0x0001;
  private static final int ACC_PRIVATE = 0x0002;
  private static final int ACC_SUPER = 0x0020;
  private static final int ACC_NATIVE = 0x0100;

  private static final String REPLACING_JAR =
      """
      tasks.jar { enabled = false }
      tasks.register<Jar>("shadowLike") {
          archiveClassifier = ""
          duplicatesStrategy = DuplicatesStrategy.EXCLUDE
          from("rewritten")
          from(sourceSets.main.get().output)
      }
      tasks.assemble { dependsOn("shadowLike") }
      """;

  @TempDir Path dir;

  @Test
  void aRewrittenClassThatWidensNothingPasses() {
    FixtureProject project = project(ACC_PRIVATE);

    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(result.getOutput())
        .doesNotContain("[GB0601]")
        .doesNotContain("opened classes leaked");
  }

  @Test
  void aRewrittenClassThatGrantsMoreAccessFails() {
    FixtureProject project = project(ACC_PUBLIC);

    BuildResult result = project.runner(CURRENT_GRADLE, "build").buildAndFail();

    assertThat(result.getOutput())
        .contains("[GB0601] shop-1.0.0.jar!/com/acme/shop/PriceCalculator.class")
        .contains("access flags wider than the compiler output");
  }

  private FixtureProject project(int discountAccess) {
    FixtureProject project = FixtureProject.in(dir).build(REPLACING_JAR).write();
    try {
      Path rewritten = dir.resolve("rewritten/com/acme/shop/PriceCalculator.class");
      Files.createDirectories(rewritten.getParent());
      Files.write(rewritten, classFile(discountAccess));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return project;
  }

  /**
   * A class file with the member {@code applyDiscount(BigDecimal)} of the given access. It is
   * neither the compiler output nor the opened class, as if a packaging tool had rewritten it, and
   * only its access flags are read.
   */
  private static byte[] classFile(int discountAccess) {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (DataOutputStream out = new DataOutputStream(bytes)) {
      out.writeInt(0xCAFEBABE);
      out.writeShort(0);
      out.writeShort(61);
      out.writeShort(7); // constant pool count: 6 entries + 1
      utf8(out, "com/acme/shop/PriceCalculator"); // 1
      out.writeByte(7); // 2: class
      out.writeShort(1);
      utf8(out, "java/lang/Object"); // 3
      out.writeByte(7); // 4: class
      out.writeShort(3);
      utf8(out, "applyDiscount"); // 5
      utf8(out, "(Ljava/math/BigDecimal;)Ljava/math/BigDecimal;"); // 6
      out.writeShort(ACC_PUBLIC | ACC_SUPER);
      out.writeShort(2);
      out.writeShort(4);
      out.writeShort(0); // interfaces
      out.writeShort(0); // fields
      out.writeShort(1); // methods
      out.writeShort(discountAccess | ACC_NATIVE);
      out.writeShort(5);
      out.writeShort(6);
      out.writeShort(0); // method attributes
      out.writeShort(0); // class attributes
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return bytes.toByteArray();
  }

  private static void utf8(DataOutputStream out, String value) throws IOException {
    out.writeByte(1);
    out.writeUTF(value);
  }
}
