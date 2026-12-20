/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdtls;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.core.search.SearchMatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The parts of the command handler that need no language server. */
class GlassBoxCommandHandlerTest {

  @Test
  void fileUrisHaveTheFormOfLspClients() {
    // On Windows the path carries a drive (file:/D:/tmp/...); the form is the same on every system.
    URI location = Path.of("/tmp/a b/C.java").toAbsolutePath().toUri();
    URI shortForm = URI.create("file:" + location.getRawPath());

    assertThat(shortForm.toString()).startsWith("file:/").doesNotStartWith("file://");
    assertThat(GlassBoxCommandHandler.lspUri(shortForm))
        .isEqualTo("file://" + location.getRawPath())
        .startsWith("file:///")
        .endsWith("/tmp/a%20b/C.java");
    assertThat(GlassBoxCommandHandler.lspUri(URI.create("jdt://contents/x")))
        .isEqualTo("jdt://contents/x");
  }

  @Test
  void aDocumentUriKeepsItsFileAndNonFileUrisStay() {
    URI encoded = GlassBoxCommandHandler.location("file:///tmp/a%20b/C.java");

    assertThat(Path.of(encoded).endsWith(Path.of("a b", "C.java"))).isTrue();
    assertThat(GlassBoxCommandHandler.location("jdt://contents/x"))
        .isEqualTo(URI.create("jdt://contents/x"));
  }

  @Test
  @EnabledOnOs(OS.WINDOWS)
  void aWindowsDriveWithAnEncodedColonBecomesTheFormOfTheWorkspace() {
    URI location = GlassBoxCommandHandler.location("file:///c%3A/Users/a%20b/C.java");

    assertThat(location.getRawPath()).doesNotContain("%3A");
    assertThat(Path.of(location).toString()).endsWith("Users\\a b\\C.java");
    assertThat(Path.of(location).getRoot().toString()).isEqualToIgnoringCase("c:\\");
  }

  @Test
  void aCompletionNeedingAnImportCarriesTheShortFormAndTheImportEdit() {
    String source = "package a;\n\nimport x.Y;\n\n@GlassBoxFor(accept = ) class A {}";
    String qualified = "com.macstab.glassbox.api.Conflict";

    Map<String, Object> entry =
        GlassBoxCommandHandler.annotationCompletion(
            source,
            new com.macstab.glassbox.jdt.fixes.AnnotationCompletions.Item(
                "Conflict.OVERRIDE", qualified + ".OVERRIDE", "Conflict.OVERRIDE", qualified));

    assertThat(entry)
        .containsEntry("label", "Conflict.OVERRIDE")
        .containsEntry("text", qualified + ".OVERRIDE")
        .containsEntry("shortText", "Conflict.OVERRIDE")
        .containsEntry(
            "importEdit",
            Map.of(
                "start",
                Map.of("line", 3, "character", 0),
                "newText",
                "import " + qualified + ";\n"));
    // An import alone, or a short form alone, makes no short form to insert.
    assertThat(
            GlassBoxCommandHandler.annotationCompletion(
                source,
                new com.macstab.glassbox.jdt.fixes.AnnotationCompletions.Item(
                    "Conflict.OVERRIDE", qualified + ".OVERRIDE", null, qualified)))
        .containsOnlyKeys("label", "text");
    assertThat(
            GlassBoxCommandHandler.annotationCompletion(
                source,
                new com.macstab.glassbox.jdt.fixes.AnnotationCompletions.Item(
                    "Conflict.OVERRIDE", qualified + ".OVERRIDE", "Conflict.OVERRIDE", null)))
        .containsOnlyKeys("label", "text");
    // Nothing to import: the plain pair, as before.
    assertThat(
            GlassBoxCommandHandler.annotationCompletion(
                source,
                new com.macstab.glassbox.jdt.fixes.AnnotationCompletions.Item("1.3.0", "1.3.0")))
        .containsOnlyKeys("label", "text");
  }

  @Test
  void otherCommandsAndMissingArgumentsGiveNothing() throws Exception {
    GlassBoxCommandHandler handler = new GlassBoxCommandHandler();
    assertThat(handler.executeCommand("other", List.of(), null)).isEqualTo(List.of());
    assertThat(handler.executeCommand(GlassBoxCommandHandler.FIXES, List.of("x"), null))
        .isEqualTo(List.of());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        GlassBoxCommandHandler.OPENED,
        GlassBoxCommandHandler.USES,
        GlassBoxCommandHandler.COMPLETIONS,
        GlassBoxCommandHandler.TEST_CLASSPATH,
        GlassBoxCommandHandler.DECLARATIONS,
      })
  void aCommandWithoutItsArgumentsGivesNothingWithoutTouchingTheWorkspace(String command)
      throws Exception {
    GlassBoxCommandHandler handler = new GlassBoxCommandHandler();

    assertThat(handler.executeCommand(command, List.of(), null)).isEqualTo(List.of());
  }

  @Test
  void aTestClasspathNeedsTheProjectAndTheLaunchClassPath() throws Exception {
    assertThat(
            new GlassBoxCommandHandler()
                .executeCommand(GlassBoxCommandHandler.TEST_CLASSPATH, List.of("demo"), null))
        .isEqualTo(List.of());
  }

  @Test
  void usesNeedsTheDocumentAndAPosition() throws Exception {
    GlassBoxCommandHandler handler = new GlassBoxCommandHandler();
    assertThat(handler.executeCommand(GlassBoxCommandHandler.USES, List.of("file:/a"), null))
        .isEqualTo(List.of());
  }

  @Test
  void positionArgumentsBecomeAnOffsetOrMinusOneIfMalformed() {
    String source = "class A {\n  int x;\n}\n";

    assertThat(GlassBoxCommandHandler.positionOffset(source, Map.of("line", 1, "character", 2)))
        .isEqualTo(source.indexOf("int x"));
    assertThat(GlassBoxCommandHandler.positionOffset(source, "not a position")).isEqualTo(-1);
    assertThat(GlassBoxCommandHandler.positionOffset(source, Map.of("line", 1))).isEqualTo(-1);
  }

  @Test
  void aSearchMatchWithoutAResourceHasNoLocation() throws Exception {
    SearchMatch match = new SearchMatch(null, SearchMatch.A_ACCURATE, 0, 0, null, null);

    assertThat(GlassBoxCommandHandler.locationOf(match)).isNull();
  }
}
