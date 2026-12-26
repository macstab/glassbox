/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.objectweb.asm.Opcodes;

import com.macstab.glassbox.rules.RuleId;

/** Interfaces, annotation types and their private methods are opened like classes. */
class InterfaceOpeningTest {

  private static final Map<String, String> SOURCES =
      Map.of(
          "com/acme/Port.java",
          """
          package com.acme;
          import com.macstab.glassbox.GlassBox;
          @GlassBox("exercised by the test")
          interface Port {
            default int send(int value) { return twice(value) + scale(value); }
            @GlassBox("exercised by the test") private int twice(int value) { return 2 * value; }
            @GlassBox("exercised by the test") private static int scale(int value) { return value; }
            @GlassBox("exercised by the test") interface Listener { void on(); }
          }
          """,
          "com/acme/Marker.java",
          """
          package com.acme;
          import com.macstab.glassbox.GlassBox;
          @GlassBox("exercised by the test")
          @interface Marker { String value() default ""; }
          """,
          "com/acme/Outer.java",
          """
          package com.acme;
          import com.macstab.glassbox.GlassBox;
          public class Outer {
            @GlassBox("exercised by the test") private interface Hidden { int id(); }
            @GlassBox(value = "exercised by the test", visibility = GlassBox.PACKAGE) private @interface Tag {}
          }
          """,
          "com/acme/Adapter.java",
          """
          package com.acme;
          class Adapter implements Port {}
          """);

  static IntStream releases() {
    return Fixtures.releases();
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void opensInterfacesAnnotationTypesAndPrivateInterfaceMethods(int release, @TempDir Path dir)
      throws Exception {
    Path classes = Fixtures.compile(dir.resolve("main"), release, SOURCES);
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(classes, out, Options.defaults());

    assertThat(report.hasErrors()).as(report.toJson()).isFalse();
    Bytecode port = Bytecode.of(out, "com/acme/Port");
    assertThat(port.access() & Opcodes.ACC_PUBLIC).isNotZero();
    assertThat(port.access() & Opcodes.ACC_INTERFACE).isNotZero();
    assertThat(port.methodAccess("twice", "(I)I")).isEqualTo(Opcodes.ACC_PUBLIC);
    assertThat(port.methodAccess("scale", "(I)I"))
        .isEqualTo(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC);
    assertThat(Bytecode.of(out, "com/acme/Marker").access() & Opcodes.ACC_PUBLIC).isNotZero();
    // Interface members can only be public or private: PACKAGE on a member type of a class stays
    // PACKAGE, but the nested interface itself may be public.
    assertThat(Bytecode.of(out, "com/acme/Outer$Hidden").access() & Opcodes.ACC_PUBLIC).isNotZero();

    // The opened private method is now a default method; calls keep working.
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {out.toUri().toURL()}, getClass().getClassLoader())) {
      Class<?> adapter = loader.loadClass("com.acme.Adapter");
      var constructor = adapter.getDeclaredConstructor();
      constructor.setAccessible(true);
      Object instance = constructor.newInstance();
      Class<?> portType = loader.loadClass("com.acme.Port");
      assertThat(portType.getMethod("send", int.class).invoke(instance, 3)).isEqualTo(9);
      assertThat(portType.getMethod("twice", int.class).invoke(instance, 3)).isEqualTo(6);
      assertThat(portType.getMethod("twice", int.class).isDefault()).isTrue();
    }
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void reportsImplementersThatWouldOverrideOrConflict(int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of(
                "com/acme/Port.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                interface Port {
                  default int send() { return id(); }
                  @GlassBox("exercised by the test") private int id() { return 1; }
                }
                """,
                "com/acme/Other.java",
                """
                package com.acme;
                interface Other { default int id() { return 2; } }
                """,
                "com/acme/Overriding.java",
                """
                package com.acme;
                class Overriding implements Port { public int id() { return 3; } }
                """,
                "com/acme/Both.java",
                """
                package com.acme;
                class Both implements Port, Other {}
                """));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics())
        .filteredOn(d -> d.rule() == RuleId.GB0301)
        .extracting(d -> d.message())
        .anySatisfy(m -> assertThat(m).contains("com.acme.Overriding declares"))
        .anySatisfy(m -> assertThat(m).contains("com.acme.Both also inherits the default method"));
    assertThat(report.hasErrors()).isTrue();
  }
}
