/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.gradle.api.artifacts.component.ComponentArtifactIdentifier;
import org.gradle.api.artifacts.component.ComponentIdentifier;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;
import org.gradle.api.artifacts.result.ResolvedArtifactResult;
import org.gradle.api.artifacts.result.ResolvedVariantResult;
import org.gradle.api.capabilities.Capability;
import org.junit.jupiter.api.Test;

class SuiteWiringTest {

  private static final Object OPENED = "opened classes";
  private static final Object RESOURCES = "main resources";

  private final File classes = new File("main/classes");
  private final File jar = new File("libs/app.jar");
  private final File library = new File("lib/a.jar");
  private final File libraryCopy = new File("copies/a.jar");
  private final File other = new File("lib/b.jar");
  private final File shadow = new File("libs/app-all.jar");

  private List<Object> order(File... classpath) {
    return SuiteWiring.inOriginalOrder(
        List.of(classpath),
        Map.of(library, libraryCopy),
        Set.of(classes),
        Set.of(jar),
        Set.of(shadow),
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

  @Test
  void anotherArtifactOfTheProjectStaysWithTheOpenedClassesRightBeforeIt() {
    assertThat(order(other, shadow, library)).containsExactly(other, OPENED, shadow, libraryCopy);
  }

  @Test
  void theOpenedClassesComeOnlyOnceEvenIfTheClassDirectoriesAndAnotherArtifactAreThere() {
    assertThat(order(classes, shadow)).containsExactly(OPENED, shadow);
  }

  @Test
  void onlyTheDefaultCapabilityOfThisProjectCarriesItsMainClasses() {
    File mine = new File("mine.jar");
    File fixtures = new File("fixtures.jar");
    File sibling = new File("sibling.jar");
    File external = new File("external.jar");
    File unnamed = new File("unnamed.jar");

    assertThat(
            SuiteWiring.ownMainArtifacts(
                List.of(
                    artifact(mine, project(":", "app"), "app"),
                    artifact(fixtures, project(":", "app"), "app-test-fixtures"),
                    artifact(sibling, project(":lib", "lib"), "lib"),
                    artifact(
                        external,
                        proxy(ComponentIdentifier.class, (method, args) -> "external"),
                        "x"),
                    artifact(unnamed, project(":", "app"))),
                ":",
                "app"))
        .containsExactlyInAnyOrder(mine, unnamed);
  }

  private static ComponentIdentifier project(String buildTreePath, String name) {
    return proxy(
        ProjectComponentIdentifier.class,
        (method, args) -> method.getName().equals("getBuildTreePath") ? buildTreePath : name);
  }

  private static ResolvedArtifactResult artifact(
      File file, Object component, String... capabilities) {
    Object id = proxy(ComponentArtifactIdentifier.class, (method, args) -> component);
    Object variant =
        proxy(
            ResolvedVariantResult.class,
            (method, args) ->
                Arrays.stream(capabilities)
                    .map(name -> proxy(Capability.class, (m, a) -> name))
                    .toList());
    return proxy(
        ResolvedArtifactResult.class,
        (method, args) ->
            switch (method.getName()) {
              case "getFile" -> file;
              case "getId" -> id;
              default -> variant;
            });
  }

  private interface Answer {
    Object answer(Method method, Object[] args);
  }

  @SuppressWarnings("unchecked")
  private static <T> T proxy(Class<T> type, Answer answer) {
    return (T)
        Proxy.newProxyInstance(
            type.getClassLoader(),
            new Class<?>[] {type},
            (p, method, args) -> answer.answer(method, args));
  }
}
