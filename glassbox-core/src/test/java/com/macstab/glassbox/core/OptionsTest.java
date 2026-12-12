/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.macstab.glassbox.rules.Policy;

class OptionsTest {

  @Test
  void withClasspathReplacesOnlyTheClasspath() {
    Policy policy = Policy.builder().build();
    Options base = Options.defaults().withPolicy(policy).withSourceRoots(List.of(Path.of("src")));

    Options changed = base.withClasspath(List.of(Path.of("lib.jar")));

    assertThat(changed.classpath()).containsExactly(Path.of("lib.jar"));
    assertThat(changed.policy()).isSameAs(policy);
    assertThat(changed.sourceRoots()).containsExactly(Path.of("src"));
    assertThat(base.classpath()).isEmpty();
  }

  @Test
  void theListsAreCopiedSoLaterChangesDoNotReachTheOptions() {
    List<Path> classpath = new ArrayList<>(List.of(Path.of("a.jar")));

    Options options = Options.defaults().withClasspath(classpath);
    classpath.add(Path.of("b.jar"));

    assertThat(options.classpath()).containsExactly(Path.of("a.jar"));
  }
}
