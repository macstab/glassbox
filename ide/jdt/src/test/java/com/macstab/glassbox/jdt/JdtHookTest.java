/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.invoke.MethodHandle;

import org.junit.jupiter.api.Test;

/**
 * {@link JdtHook#handles()}, the transport the woven classes read by reflection, and {@link
 * JdtHook#nestmate}'s fallback on failure.
 */
class JdtHookTest {

  @Test
  void handlesAreNullBeforePublishAndAFreshArrayAfterward() {
    assertThat(JdtHook.handles()).isNull();

    JdtHook.publish("2.0.0");
    MethodHandle[] first = JdtHook.handles();
    MethodHandle[] second = JdtHook.handles();

    assertThat(first).isNotNull().hasSize(JdtHook.HOOKS.size());
    // Cloned on every read: the woven field assignment must not alias the published array.
    assertThat(first).isNotSameAs(second).isEqualTo(second);
    assertThat(System.getProperty(JdtHook.KEY)).isEqualTo("2.0.0");
  }

  @Test
  void nestmateFallsBackToTheCompilersAnswerOnFailure() {
    // hashCode() fails inside JdtAccess.isAllowedPair's lookup, uncaught without the guard.
    Object self =
        new Object() {
          @Override
          public int hashCode() {
            throw new IllegalStateException("GlassBox: boom");
          }
        };

    assertThat(JdtHook.nestmate(false, self, new Object())).isFalse();
    assertThat(JdtHook.nestmate(true, self, new Object())).isTrue();
  }
}
