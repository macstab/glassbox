/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdtls;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.core.search.SearchMatch;
import org.junit.jupiter.api.Test;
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
