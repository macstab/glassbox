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

  // ---- where a type comes from, to tell its module

  /** A type binding: {@code SourceTypeBinding} has a scope, {@code BinaryTypeBinding} none. */
  private record TypeBinding(Object scope, char[] fileName) {
    @SuppressWarnings("unused")
    char[] getFileName() {
      return fileName;
    }
  }

  private record ClassScope(Unit unit) {
    @SuppressWarnings("unused")
    Unit referenceCompilationUnit() {
      return unit;
    }
  }

  private static final String ACCESSING = "/checkout/src/test/java/com/shop/CalcTest.java";

  private Path accessingFile() {
    return dir.resolve("ws" + ACCESSING);
  }

  private Path locationOf(Object scope, String fileName) {
    return JdtBindings.location(
        new TypeBinding(scope, fileName == null ? null : fileName.toCharArray()),
        ACCESSING,
        accessingFile());
  }

  @Test
  void aSourceTypeWithAResourceComesFromTheResourcesLocation() {
    Path onDisk = dir.resolve("ws/checkout/src/main/java/com/acme/Calc.java");
    Unit unit =
        unitOf(
            new BuilderSourceFile(
                "/checkout/src/main/java/com/acme/Calc.java",
                new Resource(new Location(onDisk.toString()))));

    assertThat(locationOf(new ClassScope(unit), "/checkout/src/main/java/com/acme/Calc.java"))
        .isEqualTo(onDisk);
  }

  @Test
  void aWorkspacePathResolvesAsTheAccessingUnitsNameResolves() {
    // A source type not open in an editor, or a class file of the workspace: no resource.
    assertThat(locationOf(new ClassScope(unitOf(new Object())), "/checkout/src/main/java/A.java"))
        .isEqualTo(dir.resolve("ws/checkout/src/main/java/A.java"));
    assertThat(locationOf(null, "/pricing/bin/main/com/acme/Calc.class"))
        .isEqualTo(dir.resolve("ws/pricing/bin/main/com/acme/Calc.class"));
  }

  @Test
  void aClassFileOrAJarOnTheDiskIsTheLocationAsTheCompilerNamesIt() throws Exception {
    Path jar = Files.writeString(dir.resolve("calc.jar"), "");
    Path classFile = Files.writeString(dir.resolve("Calc.class"), "");

    assertThat(locationOf(null, jar + "|com/acme/Calc.class")).isEqualTo(jar);
    assertThat(locationOf(null, classFile.toString())).isEqualTo(classFile);
    assertThat(locationOf(null, null)).isNull();
  }

  /** The handle identifier of a package fragment root, as the IDE gives it: "=project/path". */
  private static String memento(String project, String path) {
    return "=" + project + "/" + path.replace("/", "\\/");
  }

  @Test
  void aJarOfTheIdeIsNamedByTheMementoOfItsRootAndEntry() throws Exception {
    Path jar = Files.writeString(dir.resolve("calc.jar"), "");
    String entry = "|com/acme/Calc.class";

    // An external jar: its path on the disk, with the separators escaped.
    assertThat(locationOf(null, memento("checkout", jar.toString().replace('\\', '/')) + entry))
        .isEqualTo(jar);
    // A jar of the project: the path relative to the project, which is a workspace path.
    assertThat(locationOf(null, memento("checkout", "lib/calc.jar") + entry))
        .isEqualTo(dir.resolve("ws/checkout/lib/calc.jar"));
    // A jar of another project: its workspace path.
    assertThat(locationOf(null, memento("checkout", "/pricing/lib/calc.jar") + entry))
        .isEqualTo(dir.resolve("ws/pricing/lib/calc.jar"));
  }

  @Test
  void aMementoNamesTheProjectAndThePathEscapedAndStopsAtTheAttributesOfTheClasspathEntry() {
    String entry = "|com/acme/Calc.class";

    assertThat(locationOf(null, "=my\\/app/lib\\/a\\=b.jar" + entry))
        .isEqualTo(dir.resolve("ws/my/app/lib/a=b.jar"));
    assertThat(locationOf(null, "=checkout/lib\\/calc.jar=/source=/src.zip=/" + entry))
        .isEqualTo(dir.resolve("ws/checkout/lib/calc.jar"));
    assertThat(locationOf(null, "=checkout/\\/jdk\\/lib\\/jrt-fs.jar`java.base" + entry))
        .isEqualTo(dir.resolve("ws/jdk/lib/jrt-fs.jar"));
  }

  @Test
  void aJarOnAWindowsDriveIsNeverMistakenForAWorkspacePath() {
    // Not on this disk, and not a path that may be put behind the workspace's prefix.
    assertThat(locationOf(null, memento("checkout", "C:/Users/dev/lib/calc.jar") + "|A.class"))
        .isEqualTo(Path.of("C:/Users/dev/lib/calc.jar"));
    assertThat(locationOf(null, "C:/Users/dev/lib/calc.jar|A.class"))
        .isEqualTo(Path.of("C:/Users/dev/lib/calc.jar"));
  }

  @Test
  void aNameIsRebasedOnlyWhereItSharesTheWorkspacesPrefix() {
    Path disk = Path.of("/disk/checkout/src/test/java/X.java");

    // The project's directory has another name than the project.
    assertThat(JdtBindings.rebased("/co/src/main/java/C.java", "/co/src/test/java/X.java", disk))
        .isEqualTo(Path.of("/disk/checkout/src/main/java/C.java"));
    assertThat(JdtBindings.rebased("/pricing/C.java", "/co/src/test/java/X.java", disk))
        .isEqualTo(Path.of("/pricing/C.java"));
    // The batch compiler names the files on the disk: nothing to swap.
    assertThat(JdtBindings.rebased("/lib/C.class", disk.toString(), disk))
        .isEqualTo(Path.of("/lib/C.class"));
    assertThat(JdtBindings.rebased("/ws/c/D.java", "/ws/a/B.java", Path.of("a/B.java")))
        .isEqualTo(Path.of("c/D.java"));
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
    assertThat(JdtBindings.type(new Scope(null), "a.B")).isNull();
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
