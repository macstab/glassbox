/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;

class GlassBoxExtensionTest {

  private final Project project = ProjectBuilder.builder().build();

  @Test
  void theAccessHelpersAddToTheSameListsAsThePropertiesDo() {
    GlassBoxExtension.Access access =
        project.getObjects().newInstance(GlassBoxExtension.Access.class);

    access.testPackage("com.acme.a", "com.acme.b");
    access.testClass("{class}Test");
    access.denyTestPackage("com.acme.legacy");
    access.denyTestClass(".*Slow.*", ".*Flaky.*");
    access.getTestClasses().add("{class}IT");

    assertThat(access.getTestPackages().get()).containsExactly("com.acme.a", "com.acme.b");
    assertThat(access.getTestClasses().get()).containsExactly("{class}Test", "{class}IT");
    assertThat(access.getDenyTestPackages().get()).containsExactly("com.acme.legacy");
    assertThat(access.getDenyTestClasses().get()).containsExactly(".*Slow.*", ".*Flaky.*");
  }

  @Test
  void theAccessBlockConfiguresTheNestedRules() {
    GlassBoxExtension extension = project.getObjects().newInstance(GlassBoxExtension.class);

    extension.access(access -> access.testClass("{class}Test"));
    extension.targets(targets -> targets.deny(".*\\.api\\..*"));
    extension.members(members -> members.denyTypes("char\\[\\]"));

    assertThat(extension.getAccess().getTestClasses().get()).containsExactly("{class}Test");
    assertThat(extension.getTargets().getDeny().get()).containsExactly(".*\\.api\\..*");
    assertThat(extension.getMembers().getDenyTypes().get()).containsExactly("char\\[\\]");
  }
}
