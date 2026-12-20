/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.macstab.glassbox.rules.Policy;

/** What completion offers inside the arguments of GlassBox's annotations. */
class AnnotationCompletionsTest {

  private static final Policy SNAPSHOT = Policy.builder().projectVersion("1.2.0-SNAPSHOT").build();

  /** Completes at the {@code |} of {@code source}. */
  private static AnnotationCompletions.Completions at(String source, Policy policy) {
    int cursor = source.indexOf('|');
    return AnnotationCompletions.at(source.replace("|", ""), cursor, policy);
  }

  private static List<String> texts(AnnotationCompletions.Completions completions) {
    return completions.items().stream().map(AnnotationCompletions.Item::text).toList();
  }

  @Test
  void untilOffersTheReleaseTheNextMinorAndTheNextMajorOfTheProjectVersion() {
    String source = "class C { @GlassBox(value = \"why\", until = \"|\") int x; }";

    AnnotationCompletions.Completions completions = at(source, SNAPSHOT);

    assertThat(texts(completions)).containsExactly("1.2.0", "1.3.0", "2.0.0");
    // The versions replace what is between the quotes.
    assertThat(completions.replaceStart()).isEqualTo(source.indexOf('|'));
  }

  @Test
  void untilFiltersByWhatIsTypedAndNeedsAKnownVersion() {
    assertThat(texts(at("@GlassBox(until = \"1.3|\") int x;", SNAPSHOT))).containsExactly("1.3.0");
    assertThat(texts(at("@GlassBox(until = \"|\") int x;", Policy.defaults()))).isEmpty();
    // Not the value of until: a reason is free text.
    assertThat(texts(at("@GlassBox(value = \"|\") int x;", SNAPSHOT))).isEmpty();
    assertThat(texts(at("@GlassBox(\"|\") int x;", SNAPSHOT))).isEmpty();
  }

  @Test
  void acceptOffersTheConflictsOfGlassBoxAsConstantsAndAsAWholeAttribute() {
    assertThat(texts(at("@GlassBox(accept = |) int x;", Policy.defaults())))
        .containsExactly("GlassBox.OVERRIDE", "GlassBox.FRAMEWORK");
    assertThat(texts(at("@GlassBox(accept = {GlassBox.OVERRIDE, |}) int x;", Policy.defaults())))
        .containsExactly("GlassBox.OVERRIDE", "GlassBox.FRAMEWORK");
    assertThat(texts(at("@GlassBox(\"why\", |) int x;", Policy.defaults())))
        .containsExactly("accept = GlassBox.OVERRIDE", "accept = GlassBox.FRAMEWORK");
    assertThat(texts(at("@GlassBox(accept = GlassBox.FR|) int x;", Policy.defaults())))
        .containsExactly("GlassBox.FRAMEWORK");
  }

  @Test
  void acceptIsNotOfferedAgainWhereItIsDeclaredAlready() {
    assertThat(texts(at("@GlassBox(accept = GlassBox.OVERRIDE, |) int x;", Policy.defaults())))
        .isEmpty();
  }

  @Test
  void glassBoxForOffersTheConflictsQualifiedAsTheUnitWritesThem() {
    assertThat(
            texts(
                at(
                    "import com.macstab.glassbox.api.Conflict;\n@GlassBoxFor(accept = |) int x;",
                    Policy.defaults())))
        .containsExactly("Conflict.OVERRIDE", "Conflict.FRAMEWORK");
    assertThat(texts(at("@GlassBoxFor(accept = |) int x;", Policy.defaults())))
        .containsExactly(
            "com.macstab.glassbox.api.Conflict.OVERRIDE",
            "com.macstab.glassbox.api.Conflict.FRAMEWORK");
  }

  @Test
  void anUnimportedConflictIsOfferedShortWithItsImportAndQualifiedForClientsWithoutOne() {
    String qualified = "com.macstab.glassbox.api.Conflict";

    assertThat(at("@GlassBoxFor(accept = |) int x;", Policy.defaults()).items())
        .containsExactly(
            new AnnotationCompletions.Item(
                "Conflict.OVERRIDE", qualified + ".OVERRIDE", "Conflict.OVERRIDE", qualified),
            new AnnotationCompletions.Item(
                "Conflict.FRAMEWORK", qualified + ".FRAMEWORK", "Conflict.FRAMEWORK", qualified));
    assertThat(at("@GlassBoxFor(|) int x;", Policy.defaults()).items())
        .containsExactly(
            new AnnotationCompletions.Item(
                "accept = Conflict.OVERRIDE",
                "accept = " + qualified + ".OVERRIDE",
                "accept = Conflict.OVERRIDE",
                qualified),
            new AnnotationCompletions.Item(
                "accept = Conflict.FRAMEWORK",
                "accept = " + qualified + ".FRAMEWORK",
                "accept = Conflict.FRAMEWORK",
                qualified));
  }

  @Test
  void aConflictOfAnotherPackageKeepsTheQualifiedNameAndNeedsNoImport() {
    assertThat(
            at("import other.Conflict;\n@GlassBoxFor(accept = |) int x;", Policy.defaults())
                .items())
        .containsExactly(
            new AnnotationCompletions.Item(
                "com.macstab.glassbox.api.Conflict.OVERRIDE",
                "com.macstab.glassbox.api.Conflict.OVERRIDE"),
            new AnnotationCompletions.Item(
                "com.macstab.glassbox.api.Conflict.FRAMEWORK",
                "com.macstab.glassbox.api.Conflict.FRAMEWORK"));
  }

  @Test
  void theImportGoesAfterTheLastImportElseAfterThePackageElseToTheTop() {
    String name = "com.macstab.glassbox.api.Conflict";
    String line = "import " + name + ";\n";

    String afterImports = "package a;\n\nimport x.Y;\nimport z.W;\n\nclass A {}";
    assertThat(AnnotationCompletions.importInsertion(afterImports, name))
        .isEqualTo(new AnnotationCompletions.Insertion(afterImports.indexOf("\nclass"), line));
    String afterPackage = "package a;\n\nclass A {}";
    assertThat(AnnotationCompletions.importInsertion(afterPackage, name))
        .isEqualTo(new AnnotationCompletions.Insertion("package a;\n".length(), "\n" + line));
    assertThat(AnnotationCompletions.importInsertion("class A {}", name))
        .isEqualTo(new AnnotationCompletions.Insertion(0, line + "\n"));
  }

  @Test
  void auditOffersTheRiskConstants() {
    assertThat(texts(at("@GlassBoxAudit(risk = |, ticket = \"\") int x;", Policy.defaults())))
        .containsExactly(
            "GlassBoxAudit.UNRATED",
            "GlassBoxAudit.LOW",
            "GlassBoxAudit.MEDIUM",
            "GlassBoxAudit.HIGH",
            "GlassBoxAudit.CRITICAL");
    assertThat(texts(at("@GlassBoxAudit(risk = GlassBoxAudit.H|) int x;", Policy.defaults())))
        .containsExactly("GlassBoxAudit.HIGH");
    // No conflicts to accept on an audit annotation.
    assertThat(texts(at("@GlassBoxAudit(|) int x;", Policy.defaults()))).isEmpty();
  }

  @Test
  void aQualifiedAnnotationQualifiesTheConstantsTheSameWay() {
    assertThat(texts(at("@com.macstab.glassbox.GlassBox(accept = |) int x;", Policy.defaults())))
        .containsExactly(
            "com.macstab.glassbox.GlassBox.OVERRIDE", "com.macstab.glassbox.GlassBox.FRAMEWORK");
  }

  @Test
  void nothingIsOfferedOutsideTheArgumentsOfAGlassBoxAnnotation() {
    assertThat(texts(at("@GlassBox(\"why\") int |x;", SNAPSHOT))).isEmpty();
    assertThat(texts(at("@Other(accept = |) int x;", SNAPSHOT))).isEmpty();
    assertThat(texts(at("int x = |;", SNAPSHOT))).isEmpty();
    assertThat(texts(at("@GlassBox(until = \"1.0\") String s = \"|\";", SNAPSHOT))).isEmpty();
  }

  @Test
  void aStringEndingInAnEscapedBackslashIsClosed() {
    assertThat(texts(at("@GlassBox(value = \"C:\\\\\", |) int x;", Policy.defaults())))
        .containsExactly("accept = GlassBox.OVERRIDE", "accept = GlassBox.FRAMEWORK");
    // An escaped quote does not close it.
    assertThat(texts(at("@GlassBox(until = \"a\\\"|\") int x;", SNAPSHOT))).isEmpty();
  }

  @Test
  void acceptInsideAReasonIsNotADeclaredAccept() {
    assertThat(texts(at("@GlassBox(value = \"set accept = no\", |) int x;", Policy.defaults())))
        .containsExactly("accept = GlassBox.OVERRIDE", "accept = GlassBox.FRAMEWORK");
    assertThat(
            texts(
                at(
                    "@GlassBox(value = \"\"\"\n  accept = no\n  \"\"\", |) int x;",
                    Policy.defaults())))
        .containsExactly("accept = GlassBox.OVERRIDE", "accept = GlassBox.FRAMEWORK");
  }

  @Test
  void aTextBlockReasonWithALoneQuoteStaysOneString() {
    assertThat(
            texts(
                at(
                    "@GlassBox(value = \"\"\"\n  say \" hi\n  \"\"\", |) int x;",
                    Policy.defaults())))
        .containsExactly("accept = GlassBox.OVERRIDE", "accept = GlassBox.FRAMEWORK");
    // Inside the text block nothing is offered, not even for until.
    assertThat(texts(at("@GlassBox(until = \"\"\"\n  1.|\n  \"\"\") int x;", SNAPSHOT))).isEmpty();
  }

  private static final List<String> ACCEPT =
      List.of("accept = GlassBox.OVERRIDE", "accept = GlassBox.FRAMEWORK");

  @Test
  void untilIsCompletedOnGlassBoxOnly() {
    assertThat(texts(at("@GlassBoxFor(until = \"|\") int x;", SNAPSHOT))).isEmpty();
    assertThat(texts(at("@GlassBoxAudit(until = \"|\") int x;", SNAPSHOT))).isEmpty();
  }

  @Test
  void acceptIsNotOfferedOnAnAuditNorRiskOutsideOne() {
    assertThat(texts(at("@GlassBoxAudit(accept = |) int x;", Policy.defaults()))).isEmpty();
    assertThat(texts(at("@GlassBox(risk = |) int x;", Policy.defaults()))).isEmpty();
    assertThat(texts(at("@GlassBox(visibility = |) int x;", Policy.defaults()))).isEmpty();
  }

  @Test
  void aQualifiedGlassBoxForOffersTheConflictQualifiedTheSameWayWithItsImport() {
    String qualified = "com.macstab.glassbox.api.Conflict";

    assertThat(
            at("@" + "com.macstab.glassbox.api.GlassBoxFor(accept = |) int x;", Policy.defaults())
                .items())
        .containsExactly(
            new AnnotationCompletions.Item(
                "Conflict.OVERRIDE", qualified + ".OVERRIDE", "Conflict.OVERRIDE", qualified),
            new AnnotationCompletions.Item(
                "Conflict.FRAMEWORK", qualified + ".FRAMEWORK", "Conflict.FRAMEWORK", qualified));
  }

  @Test
  void aWildcardImportOfTheApiPackageLetsConflictBeWrittenShort() {
    assertThat(
            texts(
                at(
                    "import com.macstab.glassbox.api.*;\n@GlassBoxFor(accept = |) int x;",
                    Policy.defaults())))
        .containsExactly("Conflict.OVERRIDE", "Conflict.FRAMEWORK");
  }

  @Test
  void anAcceptAfterTheCursorIsFoundPastNestedCallsAndOnlyThere() {
    assertThat(
            texts(
                at(
                    "@GlassBox(|, value = String.valueOf(1), accept = GlassBox.OVERRIDE) int x;",
                    Policy.defaults())))
        .isEmpty();
    // A list or a string still open at the end of the unit declares nothing after the cursor.
    assertThat(texts(at("@GlassBox(|", Policy.defaults()))).isEqualTo(ACCEPT);
    assertThat(texts(at("@GlassBox(| \"accept = no", Policy.defaults()))).isEqualTo(ACCEPT);
  }

  @Test
  void aLineBreakEndsAPlainStringTheAuthorLeftOpen() {
    assertThat(texts(at("@GlassBox(value = \"why\n, |) int x;", Policy.defaults())))
        .isEqualTo(ACCEPT);
  }

  @Test
  void nestedCallsArraysAndAssignmentsDoNotEndTheArgumentBeforeTheCursor() {
    assertThat(
            texts(at("@GlassBox(value = String.format(\"%s\", 1), |) int x;", Policy.defaults())))
        .isEqualTo(ACCEPT);
    assertThat(texts(at("@GlassBox(fields = {true}, |) int x;", Policy.defaults())))
        .isEqualTo(ACCEPT);
    // An = inside a call or an array names no attribute.
    assertThat(texts(at("@GlassBox(value = f(x = 1), |) int x;", Policy.defaults())))
        .isEqualTo(ACCEPT);
    assertThat(texts(at("@GlassBox(value = {a = b}, |) int x;", Policy.defaults())))
        .isEqualTo(ACCEPT);
    // Nor does an = without a name before it.
    assertThat(texts(at("@GlassBox(\"why\" = |) int x;", Policy.defaults()))).isEqualTo(ACCEPT);
  }

  @Test
  void nothingIsOfferedInsideACallInTheArguments() {
    assertThat(texts(at("@GlassBox(accept = valueOf(|)) int x;", Policy.defaults()))).isEmpty();
  }
}
