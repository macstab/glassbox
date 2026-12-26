/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class GlassBoxForTextTest {

  @Test
  void theSimpleQualifiedAndRepeatedFormsAreDeclarations() {
    assertThat(GlassBoxForText.declares("@GlassBoxFor(type = X.class) class T {}")).isTrue();
    assertThat(GlassBoxForText.declares("@ com.macstab.glassbox.api.GlassBoxFor class T {}"))
        .isTrue();
    assertThat(GlassBoxForText.declares("@GlassBoxFor.List({}) class T {}")).isTrue();
    assertThat(GlassBoxForText.declares("\\u0040GlassBoxFor class T {}")).isTrue();
  }

  @Test
  void commentsAndLiteralsAreNoDeclarations() {
    assertThat(GlassBoxForText.declares("// @GlassBoxFor\nclass T {}")).isFalse();
    assertThat(GlassBoxForText.declares("/* @GlassBoxFor\n */ class T {}")).isFalse();
    assertThat(GlassBoxForText.declares("class T { String s = \"a \\\" @GlassBoxFor\"; }"))
        .isFalse();
    assertThat(GlassBoxForText.declares("class T { String s = \"\"\"\n@GlassBoxFor\n\"\"\"; }"))
        .isFalse();
    assertThat(GlassBoxForText.declares("class T { char c = '\"'; } // @GlassBoxFor")).isFalse();
  }

  @Test
  void otherAnnotationsAndImportsAreNoDeclarations() {
    assertThat(GlassBoxForText.declares("@GlassBoxForTests class T {}")).isFalse();
    assertThat(GlassBoxForText.declares("import com.macstab.glassbox.api.GlassBoxFor;")).isFalse();
  }

  @Test
  void aDeclarationAfterACommentIsFound() {
    assertThat(GlassBoxForText.declares("/* x */ @GlassBoxFor class T {}")).isTrue();
  }

  @Test
  void anUnterminatedCommentOrLiteralHidesTheRestOfTheFile() {
    assertThat(GlassBoxForText.declares("class T {} /* @GlassBoxFor")).isFalse();
    assertThat(GlassBoxForText.declares("class T { String s = \"\"\"\n@GlassBoxFor")).isFalse();
    assertThat(GlassBoxForText.declares("class T { String s = \"@GlassBoxFor")).isFalse();
    assertThat(GlassBoxForText.declares("@GlassBoxFor class T {} /* not closed")).isTrue();
  }

  @Test
  void aUnicodeEscapedLineBreakEndsALineCommentAsItDoesForJavac() {
    // javac translates a unicode-escaped line feed before it lexes, so the annotation after it is
    // code, not comment.
    assertThat(GlassBoxForText.declares("class T { // note \\u000a @GlassBoxFor Client c; }"))
        .isTrue();
  }

  @Test
  void unicodeEscapesAreTranslatedAsJavacDoes() {
    assertThat(GlassBoxForText.declares("\\uu0040GlassBoxFor class T {}")).isTrue();
    assertThat(GlassBoxForText.declares("\\u005c\\u0040GlassBoxFor class T {}")).isTrue();
    assertThat(GlassBoxForText.declares("\\\\\\u0040GlassBoxFor class T {}")).isTrue();
    assertThat(GlassBoxForText.declares("// \\\\u000a @GlassBoxFor class T {}")).isFalse();
  }

  @Test
  void anIncompleteUnicodeEscapeStaysAsWritten() {
    assertThat(GlassBoxForText.declares("@GlassBoxFor class T {} // \\u00g0")).isTrue();
    assertThat(GlassBoxForText.declares("@GlassBoxFor class T {} // \\u")).isTrue();
    assertThat(GlassBoxForText.declares("// \\u00g0 @GlassBoxFor\nclass T {}")).isFalse();
  }
}
