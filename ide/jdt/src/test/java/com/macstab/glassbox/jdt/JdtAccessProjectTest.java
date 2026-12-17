/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyFiles;
import com.macstab.glassbox.rules.TestSources;

/**
 * Which project an access belongs to: the IDE names a source file by its workspace path, the policy
 * is on the disk, and a project without GlassBox gets no access. The fakes have the shape of the
 * JDT classes the agent reads reflectively.
 */
class JdtAccessProjectTest {

  private static final String WORKSPACE_PATH = "/pricing/src/test/java/com/acme/CalcTest.java";

  @TempDir Path dir;

  // ---- fakes shaped like ECJ and the resources API

  private record Location(String toOSString) {}

  private record Resource(Location location) {
    @SuppressWarnings("unused")
    Location getLocation() {
      return location;
    }
  }

  /** {@code org.eclipse.jdt.internal.core.builder.SourceFile}: the resource is a field. */
  private record BuilderSourceFile(String fileName, Resource resource) {}

  /** {@code org.eclipse.jdt.internal.core.CompilationUnit}: the resource is a method. */
  private record CoreCompilationUnit(Resource resource) {
    @SuppressWarnings("unused")
    Resource getResource() {
      return resource;
    }
  }

  private record Result(Object compilationUnit) {}

  private record Unit(Result result) {
    @SuppressWarnings("unused")
    Result compilationResult() {
      return result;
    }
  }

  private record Environment(Predicate<String> types) {
    @SuppressWarnings("unused")
    Object getType(char[][] compoundName) {
      String name =
          String.join(".", java.util.Arrays.stream(compoundName).map(String::new).toList());
      return types.test(name) ? new Object() : null;
    }
  }

  private record Scope(Environment environment) {}

  private Path project(String policy) throws IOException {
    Path root = Files.createDirectories(dir.resolve("pricing"));
    Files.writeString(root.resolve("build.gradle.kts"), "");
    if (policy != null) {
      Path work = Files.createDirectories(root.resolve("build/glassbox"));
      Files.writeString(work.resolve("policy.json"), policy);
    }
    return root;
  }

  private static Unit unitOf(Object source) {
    return new Unit(new Result(source));
  }

  // ---- A7: the policy is found from the resource's location

  @Test
  void aWorkspacePathOfTheBuilderFindsThePolicyThroughTheResourceLocation() throws Exception {
    Path root = project("{\"testSourceRoots\": [\"custom/tests\"]}");
    Path onDisk = root.resolve("custom/tests/com/acme/CalcTest.java");
    Unit unit =
        unitOf(
            new BuilderSourceFile(WORKSPACE_PATH, new Resource(new Location(onDisk.toString()))));

    Path located = JdtBindings.diskPath(unit, WORKSPACE_PATH);
    Policy policy = PolicyFiles.near(located);

    assertThat(located).isEqualTo(onDisk);
    assertThat(policy.testSourceRoots()).hasSize(1);
    assertThat(Path.of(policy.testSourceRoots().get(0))).isEqualTo(root.resolve("custom/tests"));
    assertThat(TestSources.isTest(located.toString(), policy.testSourceRoots())).isTrue();
  }

  @Test
  void aWorkspacePathOfTheCoreUnitFindsThePolicyThroughTheResourceLocation() throws Exception {
    Path root = project("{\"testSourceRoots\": [\"custom/tests\"]}");
    Path onDisk = root.resolve("custom/tests/com/acme/CalcTest.java");
    Unit unit = unitOf(new CoreCompilationUnit(new Resource(new Location(onDisk.toString()))));

    assertThat(JdtBindings.diskPath(unit, WORKSPACE_PATH)).isEqualTo(onDisk);
  }

  @Test
  void aUnitWithoutAResourceKeepsThePathItWasGiven() {
    Unit batch = unitOf(new Object());
    Unit resourceWithoutLocation = unitOf(new CoreCompilationUnit(new Resource(null)));

    assertThat(JdtBindings.diskPath(batch, "/real/Calc.java"))
        .isEqualTo(Path.of("/real/Calc.java"));
    assertThat(JdtBindings.diskPath(resourceWithoutLocation, "/real/Calc.java"))
        .isEqualTo(Path.of("/real/Calc.java"));
  }

  // ---- B1: a project without GlassBox gets no access

  private static Scope scopeWithTypes(Predicate<String> types) {
    return new Scope(new Environment(types));
  }

  @Test
  void aProjectWithoutPolicyAndWithoutTheAnnotationUsesNoGlassBox() throws Exception {
    Path file = project(null).resolve("src/test/java/com/acme/CalcTest.java");

    assertThat(JdtAccess.usesGlassBox(scopeWithTypes(name -> false), file)).isFalse();
  }

  @Test
  void aProjectWithAPolicyUsesGlassBoxEvenWithoutTheAnnotationOnTheClasspath() throws Exception {
    Path file = project("{}").resolve("src/test/java/com/acme/CalcTest.java");

    assertThat(JdtAccess.usesGlassBox(scopeWithTypes(name -> false), file)).isTrue();
  }

  @Test
  void aProjectBeforeTheFirstBuildUsesGlassBoxIfTheAnnotationResolves() throws Exception {
    Path file = project(null).resolve("src/test/java/com/acme/CalcTest.java");

    assertThat(
            JdtAccess.usesGlassBox(
                scopeWithTypes(name -> name.equals("com.macstab.glassbox.GlassBox")), file))
        .isTrue();
  }
}
