/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class SuiteWiringTest {

  private static final Object OPENED = "opened classes";
  private static final Object RESOURCES = "main resources";

  private final File classes = new File("main/classes");
  private final File jar = new File("libs/app.jar");
  private final File library = new File("lib/a.jar");
  private final File libraryCopy = new File("copies/a.jar");
  private final File other = new File("lib/b.jar");

  private List<Object> order(File... classpath) {
    return SuiteWiring.inOriginalOrder(
        List.of(classpath),
        Map.of(library, libraryCopy),
        Set.of(classes),
        Set.of(jar),
        OPENED,
        RESOURCES);
  }

  @Test
  void theOpenedClassesTakeThePlaceOfTheFirstMainOutputAndTheJarLeavesItsResources() {
    assertThat(order(other, classes, library, jar))
        .containsExactly(other, OPENED, libraryCopy, RESOURCES);
  }

  @Test
  void aJarAloneIsReplacedByTheOpenedClassesAndTheResourcesItCarried() {
    assertThat(order(library, jar, other)).containsExactly(libraryCopy, OPENED, RESOURCES, other);
  }

  @Test
  void aClasspathWithoutMainOutputGetsNoOpenedClassesButItsLibraryCopies() {
    assertThat(order(other, library)).containsExactly(other, libraryCopy);
  }
}
