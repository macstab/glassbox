/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class CompilerBridgeTest {

  /** A symbol of a compiler whose API is not the JDK's: no {@code Element} the agent knows. */
  public static final class Symbol {}

  /**
   * A compiler class loader that sees no {@code javax.lang.model}: copying {@link JavacAccess} into
   * it fails with a linkage error. It counts what the copy asks it to load.
   */
  private static final class BrokenCompiler extends ClassLoader {
    final AtomicInteger requests = new AtomicInteger();

    BrokenCompiler() {
      super("broken-compiler", null);
    }

    Object symbol() throws ReflectiveOperationException, IOException {
      String name = Symbol.class.getName();
      try (InputStream in =
          CompilerBridgeTest.class.getResourceAsStream("/" + name.replace('.', '/') + ".class")) {
        byte[] bytes = in.readAllBytes();
        return defineClass(name, bytes, 0, bytes.length).getConstructor().newInstance();
      }
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
      requests.incrementAndGet();
      return super.loadClass(name, resolve);
    }
  }

  @Test
  void aCompilerTheCopyCannotBeBuiltForIsGivenUpOnceAndAnswersWithoutTheCopy() throws Exception {
    BrokenCompiler compiler = new BrokenCompiler();
    Object symbol = compiler.symbol();

    boolean first = CompilerBridge.allows(symbol, new Object());
    int afterFirst = compiler.requests.get();
    boolean second = CompilerBridge.dropsDiagnostic(symbol);

    assertThat(first).isFalse();
    assertThat(second).isFalse();
    assertThat(compiler.requests.get()).as("the build is not tried again").isEqualTo(afterFirst);
  }
}
