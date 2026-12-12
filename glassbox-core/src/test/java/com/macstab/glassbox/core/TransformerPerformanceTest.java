/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Transforms 10,000 generated classes and requires less than 2 seconds for the best of five runs.
 * Every tenth class is annotated, every class has fields, methods and virtual call sites, so the
 * dispatch analysis has real work to do.
 *
 * <p>Wall-clock limits need an otherwise idle machine, so this test only runs in the dedicated
 * {@code performanceTest} task, never in parallel with the other test tasks. Five runs, because the
 * JIT keeps getting faster: on GitHub's runners the median of pass 1 is 901 ms, of pass 5 461 ms.
 */
@Tag("performance")
class TransformerPerformanceTest {

  private static final int CLASSES = 10_000;
  private static final long LIMIT_MILLIS = 2_000;
  private static final int RUNS = 5;

  @Test
  void transformsTenThousandClassesInUnderTwoSeconds(@TempDir Path dir) throws IOException {
    Path input = generate(dir.resolve("classes"));

    long best = Long.MAX_VALUE;
    Report report = null;
    for (int run = 0; run < RUNS; run++) {
      report = GlassBoxTransformer.transform(input, dir.resolve("out" + run), Options.defaults());
      best = Math.min(best, report.durationNanos() / 1_000_000);
    }

    System.out.printf(
        "GlassBox performance: %,d classes, %,d rewritten, best of %d runs: %d ms (JDK %s)%n",
        report.stats().classes(), report.stats().rewritten(), RUNS, best, Runtime.version());
    assertThat(report.hasErrors()).isFalse();
    assertThat(report.stats().classes()).isEqualTo(CLASSES);
    assertThat(report.stats().rewritten()).isEqualTo(CLASSES / 10);
    assertThat(best).isLessThan(LIMIT_MILLIS);
  }

  private static Path generate(Path root) throws IOException {
    for (int i = 0; i < CLASSES; i++) {
      String name = "com/acme/perf/p" + (i % 50) + "/Generated" + i;
      Path file = root.resolve(name + ".class");
      Files.createDirectories(file.getParent());
      Files.write(file, generateClass(name, i % 10 == 0));
    }
    return root;
  }

  private static byte[] generateClass(String name, boolean annotated) {
    ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
    writer.visit(
        Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, "java/lang/Object", null);
    for (int f = 0; f < 5; f++) {
      FieldVisitor field = writer.visitField(Opcodes.ACC_PRIVATE, "field" + f, "I", null, null);
      if (annotated && f == 0) {
        AnnotationVisitor annotation =
            field.visitAnnotation("Lcom/macstab/glassbox/GlassBox;", false);
        annotation.visit("value", "generated");
        annotation.visitEnd();
      }
      field.visitEnd();
    }
    MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
    constructor.visitCode();
    constructor.visitVarInsn(Opcodes.ALOAD, 0);
    constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
    constructor.visitInsn(Opcodes.RETURN);
    constructor.visitMaxs(0, 0);
    constructor.visitEnd();
    for (int m = 0; m < 10; m++) {
      MethodVisitor method =
          writer.visitMethod(Opcodes.ACC_PRIVATE, "method" + m, "()I", null, null);
      if (annotated && m == 0) {
        AnnotationVisitor annotation =
            method.visitAnnotation("Lcom/macstab/glassbox/GlassBox;", false);
        annotation.visit("value", "generated");
        annotation.visitEnd();
      }
      method.visitCode();
      method.visitVarInsn(Opcodes.ALOAD, 0);
      method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, name, "method" + ((m + 1) % 10), "()I", false);
      method.visitInsn(Opcodes.IRETURN);
      method.visitMaxs(0, 0);
      method.visitEnd();
    }
    writer.visitEnd();
    return writer.toByteArray();
  }
}
