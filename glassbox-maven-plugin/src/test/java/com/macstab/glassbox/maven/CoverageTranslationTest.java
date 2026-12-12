/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CoverageTranslationTest {

  @Test
  void aFailureBeforeVerifyIsReportedByVerifyAndNeedsNoExplanation() {
    String warning =
        CoverageTranslation.warning("shop", "GlassBox: Cannot translate x.", false, false);

    assertTrue(warning.contains("The coverage recorded for shop is wrong"), warning);
    assertFalse(warning.contains("does not fail"), warning);
  }

  @Test
  void aFailureAfterVerifyUnderTheConcurrentBuilderNamesTheBuilder() {
    String warning =
        CoverageTranslation.warning("shop", "GlassBox: Cannot translate x.", true, true);

    assertTrue(warning.contains("GlassBox: Cannot translate x."), warning);
    assertTrue(warning.contains("coverage of the integration tests is wrong"), warning);
    assertTrue(warning.contains("build does not fail"), warning);
    assertTrue(warning.contains("Maven 4's concurrent builder"), warning);
    assertTrue(warning.contains("leak check runs before the integration tests"), warning);
  }

  @Test
  void aFailureAfterVerifyWithAnotherBuilderDoesNotBlameTheConcurrentBuilder() {
    String warning =
        CoverageTranslation.warning("shop", "GlassBox: Cannot translate x.", true, false);

    assertTrue(warning.contains("GlassBox: Cannot translate x."), warning);
    assertTrue(warning.contains("build does not fail"), warning);
    assertTrue(warning.contains("glassbox:verify ran before the integration tests"), warning);
    assertTrue(warning.contains("bind glassbox:verify after integration-test"), warning);
    assertFalse(warning.contains("concurrent"), warning);
  }
}
