/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GroovyDeclarationsTest {

  @TempDir Path dir;

  private File file(String name, String content) throws Exception {
    return Files.writeString(dir.resolve(name), content).toFile();
  }

  @Test
  void theSimpleAndTheQualifiedNameAreFoundAndOthersAreNot() throws Exception {
    File simple = file("B.groovy", "@GlassBoxFor(typeName = 'a.B') class B {}");
    File qualified = file("A.groovy", "@com.macstab.glassbox.api.GlassBoxFor class A {}");
    File plain = file("C.groovy", "class C {}");
    File similar = file("D.groovy", "class GlassBoxForgotten {}");

    assertThat(
            GroovyDeclarations.mentioning(
                List.of(simple, qualified, plain, similar), StandardCharsets.UTF_8))
        .containsExactly(qualified, simple);
  }

  @Test
  void aFileThatIsNotGroovyIsLeftOut() throws Exception {
    File java = file("A.java", "@GlassBoxFor class A {}");

    assertThat(GroovyDeclarations.mentioning(List.of(java), StandardCharsets.UTF_8)).isEmpty();
  }

  @Test
  void aFileThatCannotBeReadInTheEncodingIsLeftToTheCompiler() throws Exception {
    File bad = dir.resolve("Bad.groovy").toFile();
    Files.write(bad.toPath(), new byte[] {(byte) 0xC3, (byte) 0x28});

    assertThat(GroovyDeclarations.mentioning(List.of(bad), StandardCharsets.UTF_8)).isEmpty();
  }

  @Test
  void aMissingFileIsLeftToTheCompiler() {
    File missing = dir.resolve("Missing.groovy").toFile();

    assertThat(GroovyDeclarations.mentioning(List.of(missing), StandardCharsets.UTF_8)).isEmpty();
  }
}
