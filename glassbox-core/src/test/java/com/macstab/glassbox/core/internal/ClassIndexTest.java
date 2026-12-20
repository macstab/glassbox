/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

/**
 * Resolving a class or supertype outside the output lists and reads a classpath jar at most once,
 * even for several misses or several indexes of the same transformation.
 */
class ClassIndexTest {

  @Test
  void cachesAResolvedExternalClassAndNeverReopensTheJar(@TempDir Path dir) throws IOException {
    Path jar = jar(dir, "com/other/External");
    ClassIndex index = new ClassIndex(Map.of(), List.of(jar));

    assertThat(index.resolve("com/other/External")).isPresent();
    Files.delete(jar);

    assertThat(index.resolve("com/other/External"))
        .as("cached, so the deleted jar is never read again")
        .isPresent();
  }

  @Test
  void resolvesJdkClassesButNotTheClassesOfTheBuildToolsOwnClassPath() {
    ClassIndex index = new ClassIndex(Map.of(), List.of());

    assertThat(index.resolve("java/util/AbstractList")).isPresent();
    assertThat(index.resolve("org/objectweb/asm/ClassReader"))
        .as("on the class path of this JVM, but not on the classpath of the transformation")
        .isEmpty();
  }

  @Test
  void cachesTheJarListingSoAFurtherMissNeverReopensTheJar(@TempDir Path dir) throws IOException {
    Path jar = jar(dir, "com/other/External");
    ClassIndex index = new ClassIndex(Map.of(), List.of(jar));

    assertThat(index.resolve("com/other/FirstMiss")).isEmpty();
    Files.delete(jar);

    assertThat(index.resolve("com/other/SecondMiss"))
        .as("the jar's entry names were already cached by the first lookup")
        .isEmpty();
  }

  @Test
  void sharesItsCachesWithAnotherIndexOfTheSameTransformation(@TempDir Path dir)
      throws IOException {
    Path jar = jar(dir, "com/other/External");
    Map<String, Optional<ClassInfo>> external = new HashMap<>();
    Map<Path, Set<String>> jarEntryNames = new HashMap<>();
    ClassIndex first = new ClassIndex(Map.of(), List.of(jar), external, jarEntryNames);
    ClassIndex second = new ClassIndex(Map.of(), List.of(jar), external, jarEntryNames);

    assertThat(first.resolve("com/other/External")).isPresent();
    Files.delete(jar);

    assertThat(second.resolve("com/other/External"))
        .as("the second index reuses the first index's cache")
        .isPresent();
  }

  @Test
  void aClassOfANewerClassFileVersionThanAsmReadsIsUnresolvedAndRecorded(@TempDir Path dir)
      throws IOException {
    Path jar = jar(dir, "com/other/TooNew", tooNew(classFile("com/other/TooNew")));
    ClassIndex index = new ClassIndex(Map.of(), List.of(jar));

    assertThat(index.resolve("com/other/TooNew")).isEmpty();
    assertThat(index.unreadable()).containsOnlyKeys("com/other/TooNew");
  }

  @Test
  void aTruncatedClassFileIsUnresolvedAndRecorded(@TempDir Path dir) throws IOException {
    byte[] truncated = Arrays.copyOf(classFile("com/other/Broken"), 20);
    ClassIndex index = new ClassIndex(Map.of(), List.of(jar(dir, "com/other/Broken", truncated)));

    assertThat(index.resolve("com/other/Broken")).isEmpty();
    assertThat(index.unreadable()).containsOnlyKeys("com/other/Broken");
  }

  @Test
  void reportsAllUnreadableClassesAsOneWarning(@TempDir Path dir) throws IOException {
    Path jar = jar(dir, "com/other/TooNew", tooNew(classFile("com/other/TooNew")));
    ClassIndex index = new ClassIndex(Map.of(), List.of(jar));
    index.resolve("com/other/TooNew");
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());

    ClassIndex.reportUnreadable(index.unreadable(), diagnostics);
    ClassIndex.reportUnreadable(Map.of(), diagnostics);

    assertThat(diagnostics.all())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0306);
          assertThat(d.severity()).isEqualTo(Severity.WARN);
          assertThat(d.element()).isEqualTo("com.other.TooNew");
          assertThat(d.message()).contains("Unsupported class file version 74");
        });
  }

  @Test
  void severalUnreadableClassesNameTheFirstAndCountTheOthers() {
    Map<String, String> unreadable = new LinkedHashMap<>();
    unreadable.put("com/other/First", "too new");
    unreadable.put("com/other/Second", "truncated");
    unreadable.put("com/other/Third", "truncated");
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());

    ClassIndex.reportUnreadable(unreadable, diagnostics);

    assertThat(diagnostics.all())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.element()).isEqualTo("com.other.First");
          assertThat(d.message())
              .contains("(too new)")
              .endsWith("; 2 more classes could not be read either");
        });
  }

  @Test
  void aClasspathFileThatCannotBeReadAtAllFailsInsteadOfCountingAsNoArchive(@TempDir Path dir) {
    Path missing = dir.resolve("gone.jar");

    assertThatThrownBy(() -> ClassIndex.listEntries(missing, new HashMap<>()))
        .isInstanceOf(UncheckedIOException.class)
        .hasMessage("Cannot read " + missing)
        .hasCauseInstanceOf(NoSuchFileException.class);
  }

  @Test
  void aFileOnTheClasspathThatIsNoZipIsSkippedLikeAMissingEntry(@TempDir Path dir)
      throws IOException {
    Path notAZip = Files.writeString(dir.resolve("notes.txt"), "not a zip at all");
    ClassIndex index = new ClassIndex(Map.of(), List.of(notAZip));

    assertThat(index.resolve("com/other/External")).isEmpty();
    assertThat(index.unreadable()).isEmpty();
  }

  @Test
  void aCorruptJarOrZipIsUnresolvedAndRecordedByItsFileName(@TempDir Path dir) throws IOException {
    Path jar = Files.writeString(dir.resolve("broken.jar"), "not a zip at all");
    Path zip = Files.writeString(dir.resolve("Broken.ZIP"), "not a zip at all");
    ClassIndex index = new ClassIndex(Map.of(), List.of(jar, zip));

    assertThat(index.resolve("com/other/External")).isEmpty();
    assertThat(index.unreadable()).containsOnlyKeys("broken.jar", "Broken.ZIP");
  }

  private static byte[] tooNew(byte[] classFile) {
    byte[] copy = classFile.clone();
    copy[6] = 0;
    copy[7] = 74;
    return copy;
  }

  private static Path jar(Path dir, String internalName) throws IOException {
    return jar(dir, internalName, classFile(internalName));
  }

  private static Path jar(Path dir, String internalName, byte[] bytes) throws IOException {
    Path jar = dir.resolve("lib.jar");
    try (OutputStream out = Files.newOutputStream(jar);
        ZipOutputStream zip = new ZipOutputStream(out)) {
      zip.putNextEntry(new ZipEntry(internalName + ".class"));
      zip.write(bytes);
      zip.closeEntry();
    }
    return jar;
  }

  private static byte[] classFile(String internalName) {
    ClassWriter writer = new ClassWriter(0);
    writer.visit(
        Opcodes.V17,
        Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
        internalName,
        null,
        "java/lang/Object",
        null);
    writer.visitEnd();
    return writer.toByteArray();
  }
}
