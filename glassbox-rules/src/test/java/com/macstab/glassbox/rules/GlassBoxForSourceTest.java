/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/** IDE plugins write the same {@code @GlassBoxFor} source text through this class. */
class GlassBoxForSourceTest {

  @Test
  void escapesRegexMetacharactersForAnExactMatch() {
    assertThat(GlassBoxForSource.exactly("a.b[0]")).isEqualTo("a\\.b\\[0\\]");
    assertThat(GlassBoxForSource.exactly("plain")).isEqualTo("plain");
  }

  @Test
  void buildsAConstructorParameterPattern() {
    assertThat(GlassBoxForSource.constructor(List.of("java.lang.String", "int")))
        .isEqualTo("\\(java\\.lang\\.String, int\\)");
    assertThat(GlassBoxForSource.constructor(List.of())).isEqualTo("\\(\\)");
  }

  @Test
  void escapesStringLiterals() {
    assertThat(GlassBoxForSource.literal("a\"b\\c")).isEqualTo("\"a\\\"b\\\\c\"");
  }

  @Test
  void aBareTypeDeclarationSelectsAll() {
    GlassBoxForSource.Declaration declaration =
        new GlassBoxForSource.Declaration().attribute("type", "Client.class");

    assertThat(declaration.selectsAll()).isTrue();
    assertThat(declaration.toSource("GlassBoxFor")).isEqualTo("@GlassBoxFor(type = Client.class)");
  }

  @Test
  void writesASinglePatternWithoutBraces() {
    GlassBoxForSource.Declaration declaration =
        new GlassBoxForSource.Declaration()
            .attribute("type", "Client.class")
            .pattern("fields", "retries");

    assertThat(declaration.selectsAll()).isFalse();
    assertThat(declaration.toSource("GlassBoxFor"))
        .isEqualTo("@GlassBoxFor(type = Client.class, fields = \"retries\")");
  }

  @Test
  void writesSeveralUniquePatternsAsABracedListAndDeduplicates() {
    GlassBoxForSource.Declaration declaration =
        new GlassBoxForSource.Declaration()
            .attribute("typeName", "\"com.acme.Client\"")
            .pattern("methods", "reset")
            .pattern("methods", "retries")
            .pattern("methods", "reset")
            .attribute("inherited", "true");

    assertThat(declaration.toSource("GlassBoxFor"))
        .isEqualTo(
            "@GlassBoxFor(typeName = \"com.acme.Client\", methods = {\"reset\", \"retries\"},"
                + " inherited = true)");
  }

  @Test
  void writesABareAnnotationWithoutAttributes() {
    assertThat(new GlassBoxForSource.Declaration().toSource("GlassBoxFor"))
        .isEqualTo("@GlassBoxFor");
  }
}
