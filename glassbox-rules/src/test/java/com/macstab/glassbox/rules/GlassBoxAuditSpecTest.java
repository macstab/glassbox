/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

class GlassBoxAuditSpecTest {

  @Test
  void readsRiskAndTicket() {
    GlassBoxAuditSpec spec = GlassBoxAuditSpec.parse(Map.of("risk", 3, "ticket", "PAY-812"));

    assertThat(spec.risk()).isEqualTo(3);
    assertThat(spec.ticket()).isEqualTo("PAY-812");
    assertThat(spec.rated()).isTrue();
    assertThat(spec.hasTicket()).isTrue();
  }

  @Test
  void missingAttributesTakeTheAnnotationDefaults() {
    GlassBoxAuditSpec spec = GlassBoxAuditSpec.parse(Map.of());

    assertThat(spec.risk()).isZero();
    assertThat(spec.ticket()).isEmpty();
    assertThat(spec.rated()).isFalse();
    assertThat(spec.hasTicket()).isFalse();
  }

  @Test
  void aBlankTicketIsNoTicketAndUnratedStaysUnrated() {
    GlassBoxAuditSpec spec = GlassBoxAuditSpec.parse(Map.of("risk", 0, "ticket", "  "));

    assertThat(spec.rated()).isFalse();
    assertThat(spec.hasTicket()).isFalse();
  }
}
