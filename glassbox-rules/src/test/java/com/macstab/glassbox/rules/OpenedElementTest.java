/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class OpenedElementTest {

  private static final ElementInfo ELEMENT =
      Elements.method("com.acme.Calc", "apply", "()V", Visibility.PRIVATE);

  @Test
  void glassBoxCarriesTheSpecsAccessRulesAndHasNoGrants() {
    GlassBoxSpec spec =
        GlassBoxSpec.parse(
            Map.of("allow", List.of("read"), "deny", List.of("write")),
            ELEMENT,
            new Diagnostics(Policy.defaults()));

    OpenedElement opened = OpenedElement.glassBox(ELEMENT, Visibility.PUBLIC, spec);

    assertThat(opened.origin()).isEqualTo(OpenedElement.Origin.GLASSBOX);
    assertThat(opened.allow()).containsExactly(AccessKind.READ);
    assertThat(opened.deny()).containsExactly(AccessKind.WRITE);
    assertThat(opened.grants()).isEmpty();
  }

  @Test
  void glassBoxForCarriesTheGrantsAndUnrestrictedAccess() {
    OpenedElement.Grant grant =
        new OpenedElement.Grant("com.acme.CalcTest", Set.of(AccessKind.READ), Set.of());

    OpenedElement opened =
        OpenedElement.glassBoxFor(
            ELEMENT, Visibility.PUBLIC, List.of(grant), Set.of(ConflictKind.OVERRIDE));

    assertThat(opened.origin()).isEqualTo(OpenedElement.Origin.GLASSBOX_FOR);
    assertThat(opened.access()).isEqualTo(AccessRules.UNRESTRICTED);
    assertThat(opened.allow()).isEmpty();
    assertThat(opened.grants()).containsExactly(grant);
    assertThat(opened.accept()).containsExactly(ConflictKind.OVERRIDE);
  }

  @Test
  void grantDenyWinsOverAllow() {
    OpenedElement.Grant unrestricted = new OpenedElement.Grant("T", Set.of(), Set.of());
    OpenedElement.Grant allowOnlyRead =
        new OpenedElement.Grant("T", Set.of(AccessKind.READ), Set.of());
    OpenedElement.Grant deniedWrite =
        new OpenedElement.Grant("T", Set.of(), Set.of(AccessKind.WRITE));

    assertThat(unrestricted.allows(AccessKind.WRITE)).isTrue();
    assertThat(allowOnlyRead.allows(AccessKind.READ)).isTrue();
    assertThat(allowOnlyRead.allows(AccessKind.WRITE)).isFalse();
    assertThat(deniedWrite.allows(AccessKind.WRITE)).isFalse();
    assertThat(deniedWrite.allows(AccessKind.READ)).isTrue();
  }
}
