/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdtls;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The parts of the command handler that need no language server. */
class GlassBoxCommandHandlerTest {

  @Test
  void fileUrisHaveTheFormOfLspClients() {
    URI location = Path.of("/tmp/a b/C.java").toUri();
    URI shortForm = URI.create("file:" + location.getRawPath());

    assertThat(shortForm.toString()).startsWith("file:/tmp");
    assertThat(GlassBoxCommandHandler.lspUri(shortForm)).isEqualTo("file:///tmp/a%20b/C.java");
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
}
