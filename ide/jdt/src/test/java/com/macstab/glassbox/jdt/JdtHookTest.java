/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.invoke.MethodHandle;
import java.util.Properties;

import org.junit.jupiter.api.Test;

/**
 * {@code java.util.Properties} is the transport {@link JdtHook#publish} uses, because it holds any
 * value, but {@code store}/{@code list} do not: both cast every value to {@code String}, which the
 * method handles {@link JdtHook#publish} puts there are not. Documented as a limit in {@code
 * docs/ide.md}, "Limits of the agents".
 */
class JdtHookTest {

  @Test
  void listingPropertiesFailsForANonStringValue() {
    Properties properties = new Properties();
    properties.put("glassbox.probe", new MethodHandle[0]);

    assertThatThrownBy(() -> properties.list(new PrintStream(new ByteArrayOutputStream())))
        .isInstanceOf(ClassCastException.class);
  }

  @Test
  void storingPropertiesFailsForANonStringValue() {
    Properties properties = new Properties();
    properties.put("glassbox.probe", new MethodHandle[0]);

    assertThatThrownBy(() -> properties.store(new ByteArrayOutputStream(), null))
        .isInstanceOf(ClassCastException.class);
  }

  @Test
  void getAndPutStillWorkForANonStringValue() {
    Properties properties = new Properties();
    MethodHandle[] value = new MethodHandle[0];
    properties.put("glassbox.probe", value);

    assertThat(properties.get("glassbox.probe")).isSameAs(value);
  }
}
