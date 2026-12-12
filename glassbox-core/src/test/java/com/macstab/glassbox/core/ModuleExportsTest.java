/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.ModuleVisitor;
import org.objectweb.asm.Opcodes;

import com.macstab.glassbox.core.internal.ModuleExports;

/** The module descriptor of the copy exports the packages with opened elements. */
class ModuleExportsTest {

  @Test
  void exportsMissingPackagesAndWidensQualifiedExports() {
    byte[] descriptor =
        descriptor(
            "com.acme",
            Map.of("com/acme/api", List.of(), "com/acme/spi", List.of("com.acme.plugin")));

    byte[] result =
        ModuleExports.export(
            descriptor,
            new TreeSet<>(List.of("com/acme/api", "com/acme/spi", "com/acme/internal")));

    assertThat(exports(result))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "com/acme/api", List.of(),
                "com/acme/spi", List.of(),
                "com/acme/internal", List.of()));
  }

  @Test
  void leavesADescriptorThatExportsEverythingAlready() {
    byte[] descriptor = descriptor("com.acme", Map.of("com/acme/api", List.of()));
    assertThat(ModuleExports.export(descriptor, new TreeSet<>(List.of("com/acme/api"))))
        .isSameAs(descriptor);
  }

  @Test
  void recognizesDescriptorsAlsoInMultiReleaseLayouts() {
    assertThat(ModuleExports.isDescriptor("module-info.class")).isTrue();
    assertThat(ModuleExports.isDescriptor("META-INF/versions/17/module-info.class")).isTrue();
    assertThat(ModuleExports.isDescriptor("com/acme/module-info.class")).isFalse();
  }

  @Test
  void theTransformerExportsTheOpenedPackagesOfTheCopyOnly(@TempDir Path dir) throws Exception {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/internal/Calc.java",
                """
                package com.acme.internal;
                import com.macstab.glassbox.GlassBox;
                public class Calc { @GlassBox("exercised by the test") private int state; }
                """));
    byte[] descriptor = descriptor("com.acme", Map.of());
    Files.write(classes.resolve("module-info.class"), descriptor);
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(classes, out, Options.defaults());

    assertThat(report.hasErrors()).as(report.toJson()).isFalse();
    assertThat(exports(Files.readAllBytes(out.resolve("module-info.class"))))
        .containsOnlyKeys("com/acme/internal");
    assertThat(Files.readAllBytes(classes.resolve("module-info.class"))).isEqualTo(descriptor);
  }

  private static byte[] descriptor(String name, Map<String, List<String>> exports) {
    ClassWriter writer = new ClassWriter(0);
    writer.visit(Opcodes.V17, Opcodes.ACC_MODULE, "module-info", null, null, null);
    ModuleVisitor module = writer.visitModule(name, 0, null);
    module.visitRequire("java.base", Opcodes.ACC_MANDATED, null);
    exports.forEach(
        (pkg, to) -> module.visitExport(pkg, 0, to.isEmpty() ? null : to.toArray(String[]::new)));
    module.visitEnd();
    writer.visitEnd();
    return writer.toByteArray();
  }

  private static Map<String, List<String>> exports(byte[] bytes) {
    Map<String, List<String>> result = new LinkedHashMap<>();
    new ClassReader(bytes)
        .accept(
            new ClassVisitor(Opcodes.ASM9) {
              @Override
              public ModuleVisitor visitModule(String name, int access, @Nullable String version) {
                return new ModuleVisitor(Opcodes.ASM9) {
                  @Override
                  public void visitExport(String pkg, int access, String @Nullable ... modules) {
                    result.put(
                        pkg, modules == null ? List.of() : new ArrayList<>(List.of(modules)));
                  }
                };
              }
            },
            0);
    return result;
  }
}
