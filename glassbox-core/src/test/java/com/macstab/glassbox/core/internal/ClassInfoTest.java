/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

import com.macstab.glassbox.core.internal.ClassInfo.InnerClassEntry;

class ClassInfoTest {

  @Test
  void onlyANonStaticMemberClassIsAnInnerMember() {
    String name = "com/acme/Outer$Inner";
    assertThat(info(name, new InnerClassEntry(name, "com/acme/Outer", "Inner", 0)).isInnerMember())
        .isTrue();
    assertThat(
            info(name, new InnerClassEntry(name, "com/acme/Outer", "Inner", Opcodes.ACC_STATIC))
                .isInnerMember())
        .isFalse();
    // A local class has no outer class in its entry: its constructor parameters are another story.
    assertThat(info(name, new InnerClassEntry(name, null, "Inner", 0)).isInnerMember()).isFalse();
    // Only the class's own entry counts, not the entry of a class nested in it.
    assertThat(
            info("com/acme/Outer", new InnerClassEntry(name, "com/acme/Outer", "Inner", 0))
                .isInnerMember())
        .isFalse();
  }

  private static ClassInfo info(String name, InnerClassEntry entry) {
    return new ClassInfo(
        name,
        Opcodes.ACC_PUBLIC,
        null,
        List.of(),
        List.of(),
        null,
        List.of(),
        List.of(),
        List.of(entry),
        Map.of(),
        false,
        Set.of(),
        List.of());
  }
}
