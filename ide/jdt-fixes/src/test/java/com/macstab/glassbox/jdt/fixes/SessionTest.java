/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.eclipse.jdt.core.dom.ASTNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The changes of one unit, collected for one fix. */
class SessionTest {

  private static final String PATH = "main/com/acme/Pair.java";

  @TempDir Path dir;

  @Test
  void aTypeThatSharesItsLineIsAnnotatedWithoutIndentingTheType() {
    Session session = session("package com.acme;\nclass First {} class Second {}\n");

    session.annotate(type(session, 1), "@GlassBox(\"\")");

    assertThat(session.apply()).contains("class First {} @GlassBox(\"\")\nclass Second {}");
  }

  private Session session(String source) {
    Workspace workspace = new Workspace(dir).main("com/acme/Pair.java", source).parse();
    return new Session(workspace.unit(PATH), workspace.source(PATH));
  }

  private static ASTNode type(Session session, int index) {
    return (ASTNode) session.unit().types().get(index);
  }
}
