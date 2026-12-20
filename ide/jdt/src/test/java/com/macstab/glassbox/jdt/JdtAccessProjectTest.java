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

  /** A type binding: a found type, or the missing type the compiler creates for a mentioned one. */
  private record Type(boolean valid, boolean missing) {
    @SuppressWarnings("unused")
    boolean isValidBinding() {
      return valid;
    }

    @SuppressWarnings("unused")
    boolean isMissingType() {
      return missing;
    }
  }

  private static String dotted(char[][] compoundName) {
    return String.join(".", java.util.Arrays.stream(compoundName).map(String::new).toList());
  }

  private record Environment(Predicate<String> types) {
    @SuppressWarnings("unused")
    Object getType(char[][] compoundName) {
      return types.test(dotted(compoundName)) ? new Type(true, false) : null;
    }
  }

  /** The {@code getType} is declared in a superclass, as in a subclass of the environment. */
  private static class BaseEnvironment {
    @SuppressWarnings("unused")
    Object getType(char[][] compoundName) {
      return "a.B".equals(dotted(compoundName)) ? new Type(true, false) : null;
    }
  }

  private static final class DerivedEnvironment extends BaseEnvironment {}

  /** An environment of an ECJ that has no such method. */
  private record OtherEnvironment() {}

  private record Scope(Object environment) {}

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
    Unit resourceWithEmptyLocation =
        unitOf(new CoreCompilationUnit(new Resource(new Location(""))));

    assertThat(JdtBindings.diskPath(batch, "/real/Calc.java"))
        .isEqualTo(Path.of("/real/Calc.java"));
    assertThat(JdtBindings.diskPath(resourceWithoutLocation, "/real/Calc.java"))
        .isEqualTo(Path.of("/real/Calc.java"));
    assertThat(JdtBindings.diskPath(resourceWithEmptyLocation, "/real/Calc.java"))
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

  @Test
  void aProjectBeforeTheFirstBuildUsesGlassBoxIfOnlyGlassBoxForResolves() throws Exception {
    Path file = project(null).resolve("src/test/java/com/acme/CalcTest.java");

    assertThat(
            JdtAccess.usesGlassBox(
                scopeWithTypes(name -> name.equals("com.macstab.glassbox.api.GlassBoxFor")), file))
        .isTrue();
  }

  // ---- the type lookup of the access check

  @Test
  void theLookupFindsTheTypesOfEveryEnvironmentClassAndMissesTheOthers() {
    Scope plain = scopeWithTypes(name -> name.equals("a.B"));
    Scope derived = new Scope(new DerivedEnvironment());

    assertThat(JdtBindings.resolves(plain, "a.B")).isTrue();
    assertThat(JdtBindings.resolves(derived, "a.B")).isTrue();
    // The method of the first class is not applied to the second, or the other way round.
    assertThat(JdtBindings.resolves(plain, "a.B")).isTrue();
    assertThat(JdtBindings.resolves(derived, "a.C")).isFalse();
    assertThat(JdtBindings.resolves(plain, "a.C")).isFalse();
  }

  @Test
  void anEnvironmentWithoutTheLookupMethodResolvesNothingEveryTime() {
    Scope scope = new Scope(new OtherEnvironment());

    assertThat(JdtBindings.resolves(scope, "a.B")).isFalse();
    assertThat(JdtBindings.resolves(scope, "a.B")).isFalse();
    assertThat(JdtBindings.resolves(new Scope(null), "a.B")).isFalse();
  }

  @Test
  void aLookupThatFailsResolvesNothing() {
    record Failing() {
      @SuppressWarnings("unused")
      Object getType(char[][] compoundName) {
        throw new IllegalStateException("broken environment");
      }
    }

    assertThat(JdtBindings.resolves(new Scope(new Failing()), "a.B")).isFalse();
  }

  @Test
  void aMissingOrInvalidTypeDoesNotResolve() {
    record Fixed(Object type) {
      @SuppressWarnings("unused")
      Object getType(char[][] compoundName) {
        return type;
      }
    }

    assertThat(JdtBindings.resolves(new Scope(new Fixed(new Type(true, true))), "a.B")).isFalse();
    assertThat(JdtBindings.resolves(new Scope(new Fixed(new Type(false, false))), "a.B")).isFalse();
    assertThat(JdtBindings.resolves(new Scope(new Fixed(new Type(true, false))), "a.B")).isTrue();
  }
}
