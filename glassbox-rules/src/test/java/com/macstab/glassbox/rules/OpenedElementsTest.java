/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

class OpenedElementsTest {

  private static final ElementInfo FIELD =
      new ElementInfo(
          ElementKind.FIELD,
          "com.acme.Calc",
          "state",
          "I",
          Visibility.PRIVATE,
          ElementKind.CLASS,
          Set.of(ElementInfo.Flag.FINAL));

  private static final ElementInfo CONSTRUCTOR =
      new ElementInfo(
          ElementKind.CONSTRUCTOR,
          "com.acme.sdk.Client",
          "<init>",
          "(Ljava/lang/String;)V",
          Visibility.PACKAGE,
          ElementKind.CLASS,
          Set.of());

  private static final ElementInfo NESTED =
      new ElementInfo(
          ElementKind.CLASS,
          "com.acme.sdk.Client$Session",
          "Session",
          "",
          Visibility.PRIVATE,
          ElementKind.CLASS,
          Set.of(ElementInfo.Flag.STATIC));

  @Test
  void roundTripsThroughJson() {
    OpenedElements elements =
        OpenedElements.of(
            List.of(
                new OpenedElement(
                    FIELD,
                    Visibility.PUBLIC,
                    OpenedElement.Origin.GLASSBOX,
                    new AccessRules(
                        PatternList.of(List.of("com\\.acme\\..*")),
                        PatternList.of(List.of("{class}Test")),
                        PatternList.EMPTY,
                        PatternList.of(List.of("Legacy.*"))),
                    Set.of(AccessKind.READ),
                    Set.of(AccessKind.WRITE),
                    List.of(),
                    Set.of(ConflictKind.OVERRIDE)),
                OpenedElement.glassBoxFor(
                    CONSTRUCTOR,
                    Visibility.PUBLIC,
                    List.of(
                        new OpenedElement.Grant("com.acme.ClientTest", Set.of(), Set.of()),
                        new OpenedElement.Grant(
                            "com.acme.ClientIT$Nested", Set.of(AccessKind.NEW), Set.of())),
                    Set.of()),
                OpenedElement.glassBoxFor(NESTED, Visibility.PACKAGE, List.of(), Set.of())));

    OpenedElements read = OpenedElements.read(elements.toJson());

    assertThat(read.all()).isEqualTo(elements.all());
    assertThat(read.toJson()).isEqualTo(elements.toJson());
  }

  @Test
  void findsElementsByName() {
    OpenedElements elements =
        OpenedElements.of(
            List.of(
                OpenedElement.glassBoxFor(FIELD, Visibility.PUBLIC, List.of(), Set.of()),
                OpenedElement.glassBoxFor(CONSTRUCTOR, Visibility.PUBLIC, List.of(), Set.of()),
                OpenedElement.glassBoxFor(NESTED, Visibility.PUBLIC, List.of(), Set.of())));

    assertThat(elements.field("com.acme.Calc", "state")).isPresent();
    assertThat(elements.field("com.acme.Calc", "other")).isEmpty();
    assertThat(elements.method("com.acme.sdk.Client", "<init>", "(Ljava/lang/String;)V"))
        .isPresent();
    assertThat(elements.method("com.acme.sdk.Client", "<init>", "()V")).isEmpty();
    assertThat(elements.type("com.acme.sdk.Client$Session")).isPresent();
    assertThat(elements.type("com.acme.sdk.Client")).isEmpty();
  }

  @Test
  void mergesParts() {
    OpenedElements merged =
        OpenedElements.merge(
            List.of(
                OpenedElements.of(
                    List.of(
                        OpenedElement.glassBoxFor(FIELD, Visibility.PUBLIC, List.of(), Set.of()))),
                OpenedElements.EMPTY,
                OpenedElements.of(
                    List.of(
                        OpenedElement.glassBoxFor(
                            NESTED, Visibility.PUBLIC, List.of(), Set.of())))));

    assertThat(merged.all()).hasSize(2);
    assertThat(OpenedElements.merge(List.of()).isEmpty()).isTrue();
  }

  @Test
  void grantsLetDenyWinOverAllow() {
    OpenedElement.Grant grant =
        new OpenedElement.Grant(
            "com.acme.T", Set.of(AccessKind.READ, AccessKind.WRITE), Set.of(AccessKind.WRITE));

    assertThat(grant.allows(AccessKind.READ)).isTrue();
    assertThat(grant.allows(AccessKind.WRITE)).isFalse();
    assertThat(grant.allows(AccessKind.CALL)).isFalse();
    assertThat(new OpenedElement.Grant("com.acme.T", Set.of(), Set.of()).allows(AccessKind.CALL))
        .isTrue();
  }

  @Test
  void rejectsOtherFormats() {
    assertThatThrownBy(() -> OpenedElements.read("{\"format\": 2, \"elements\": []}"))
        .hasMessageContaining("Unsupported GlassBox access format 2");
    assertThatThrownBy(() -> OpenedElements.read("[]")).hasMessageContaining("JSON object");
  }
}
