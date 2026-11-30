/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Policy;

/** The policy cache keyed on the file and its last modification, {@link JavacAccess}. */
class JavacAccessPolicyCacheTest {

  @TempDir Path dir;

  @Test
  void aRewrittenPolicyFileIsPickedUpAgain() throws Exception {
    Path source = Files.createDirectories(dir.resolve("src/test/java/com/acme"));
    Path file = source.resolve("FooTest.java");
    Files.writeString(file, "package com.acme; class FooTest {}");
    Path policyDir = Files.createDirectories(dir.resolve("build/glassbox"));
    Path policyFile = policyDir.resolve("policy.json");
    Files.writeString(policyFile, "{\"moduleName\":\"first\"}", StandardCharsets.UTF_8);

    Policy before = policyFor(file);
    // A different length guarantees a different cache key even where the file system's clock
    // granularity would otherwise keep the same modification time as the first write.
    Files.writeString(policyFile, "{\"moduleName\":\"second-module\"}", StandardCharsets.UTF_8);
    Policy after = policyFor(file);

    assertThat(before.moduleName()).isEqualTo("first");
    assertThat(after.moduleName()).isEqualTo("second-module");
  }

  private static Policy policyFor(Path file) throws Exception {
    Method method = JavacAccess.class.getDeclaredMethod("policy", Path.class);
    method.setAccessible(true);
    try {
      return (Policy) method.invoke(null, file);
    } catch (InvocationTargetException e) {
      throw (Exception) e.getCause();
    }
  }
}
