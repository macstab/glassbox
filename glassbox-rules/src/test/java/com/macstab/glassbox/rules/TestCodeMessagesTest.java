/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TestCodeMessagesTest {

  @Test
  void anInheritedOnlyPatternNamesTheSuperclassWhenItIsKnown() {
    assertThat(TestCodeMessages.patternMatchesInheritedOnly("fields", "x", "Client", "Base"))
        .isEqualTo(
            "fields pattern \"x\" matches only members of Base, a superclass of Client;"
                + " add inherited = true");
  }

  @Test
  void anInheritedOnlyPatternStaysGenericWhenTheSuperclassIsUnknown() {
    assertThat(TestCodeMessages.patternMatchesInheritedOnly("fields", "x", "Client", null))
        .isEqualTo(
            "fields pattern \"x\" matches only members of a superclass of Client;"
                + " add inherited = true");
  }
}
