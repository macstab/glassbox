/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Opcodes;

import com.macstab.glassbox.rules.RuleId;

/** {@code unseal = true} lets tests extend a sealed class or implement a sealed interface. */
class UnsealTest {

  private static final Map<String, String> SEALED =
      Map.of(
          "com/acme/Shape.java",
          """
          package com.acme;
          import com.macstab.glassbox.GlassBox;
          @GlassBox(value = "exercised by the test", unseal = true)
          public abstract sealed class Shape permits Circle {}
          """,
          "com/acme/Circle.java",
          """
          package com.acme;
          public final class Circle extends Shape {}
          """,
          "com/acme/Event.java",
          """
          package com.acme;
          import com.macstab.glassbox.GlassBox;
          @GlassBox(value = "exercised by the test", unseal = true)
          public sealed interface Event permits Created {}
          """,
          "com/acme/Created.java",
          """
          package com.acme;
          public record Created() implements Event {}
          """,
          "com/acme/Kept.java",
          """
          package com.acme;
          public sealed interface Kept permits Only {}
          """,
          "com/acme/Only.java",
          """
          package com.acme;
          public final class Only implements Kept {}
          """);

  private static final Map<String, String> TESTS =
      Map.of(
          "com/acme/test/Square.java",
          """
          package com.acme.test;
          final class Square extends com.acme.Shape {}
          """,
          "com/acme/test/Deleted.java",
          """
          package com.acme.test;
          record Deleted() implements com.acme.Event {}
          """);

  @Test
  void testsExtendUnsealedTypesOfTheCopyWhileTheOriginalStaysSealed(@TempDir Path dir)
      throws Exception {
    Path classes = Fixtures.compile(dir.resolve("main"), 17, SEALED);
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(classes, out, Options.defaults());

    assertThat(report.hasErrors()).as(report.toJson()).isFalse();
    assertThat(permitted(out.resolve("com/acme/Shape.class"))).isEmpty();
    assertThat(permitted(out.resolve("com/acme/Event.class"))).isEmpty();
    assertThat(permitted(out.resolve("com/acme/Kept.class"))).containsExactly("com/acme/Only");
    assertThat(permitted(classes.resolve("com/acme/Shape.class")))
        .containsExactly("com/acme/Circle");

    assertThat(Fixtures.tryCompile(dir.resolve("tests"), 17, TESTS, out).success()).isTrue();
    assertThat(Fixtures.tryCompile(dir.resolve("original"), 17, TESTS, classes).success())
        .isFalse();
  }

  @Test
  void unsealOnATypeThatIsNotSealedIsAnError(@TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/Plain.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox(value = "exercised by the test", unseal = true)
                class Plain {}
                """));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics())
        .anySatisfy(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0104);
          assertThat(d.message()).contains("unseal");
        });
  }

  @Test
  void unsealOnAMemberIsAnError(@TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/Box.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                class Box {
                  @GlassBox(value = "exercised by the test", unseal = true)
                  private void peek() {}
                }
                """));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics())
        .anySatisfy(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0104);
          assertThat(d.message()).contains("unseal");
        });
  }

  @Test
  void unsealingAnAlreadyPublicSealedTypeDoesNotWarn(@TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/Shape.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox(value = "exercised by the test", unseal = true)
                public abstract sealed class Shape permits Circle {}
                """,
                "com/acme/Circle.java",
                """
                package com.acme;
                public final class Circle extends Shape {}
                """));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics()).extracting(d -> d.rule()).doesNotContain(RuleId.GB0102);
  }

  private static List<String> permitted(Path classFile) throws Exception {
    List<String> result = new ArrayList<>();
    new ClassReader(Files.readAllBytes(classFile))
        .accept(
            new ClassVisitor(Opcodes.ASM9) {
              @Override
              public void visitPermittedSubclass(String permittedSubclass) {
                result.add(permittedSubclass);
              }
            },
            0);
    return result;
  }
}
