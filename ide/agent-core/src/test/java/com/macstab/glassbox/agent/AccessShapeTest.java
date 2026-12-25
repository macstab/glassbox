/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.macstab.glassbox.rules.Visibility;

/** The compiler-independent shape of an access decision. */
class AccessShapeTest {

  /** A tiny type tree: {@code root -> parent -> child}, {@code other} unrelated. */
  private record Type(String name, Type superclass) {}

  private static final Type ROOT = new Type("Root", null);
  private static final Type PARENT = new Type("Parent", ROOT);
  private static final Type CHILD = new Type("Child", PARENT);
  private static final Type OTHER = new Type("Other", null);

  @Test
  void publicIsAlwaysReachable() {
    assertThat(AccessShape.reachable(Visibility.PUBLIC, false, () -> false)).isTrue();
  }

  @Test
  void packageIsReachableOnlyInTheSamePackage() {
    assertThat(AccessShape.reachable(Visibility.PACKAGE, true, () -> false)).isTrue();
    assertThat(AccessShape.reachable(Visibility.PACKAGE, false, () -> false)).isFalse();
  }

  @Test
  void protectedIsReachableInTheSamePackageOrAsASubclass() {
    assertThat(AccessShape.reachable(Visibility.PROTECTED, true, () -> false)).isTrue();
    assertThat(AccessShape.reachable(Visibility.PROTECTED, false, () -> true)).isTrue();
    assertThat(AccessShape.reachable(Visibility.PROTECTED, false, () -> false)).isFalse();
  }

  @Test
  void privateIsNeverReachable() {
    assertThat(AccessShape.reachable(Visibility.PRIVATE, true, () -> true)).isFalse();
  }

  @Test
  void aTypeIsASubclassOfItsSuperclassesAndOfNoOthers() {
    assertThat(AccessShape.isSubclass(CHILD, ROOT, t -> null, Type::superclass, Type::name))
        .isTrue();
    assertThat(AccessShape.isSubclass(CHILD, OTHER, t -> null, Type::superclass, Type::name))
        .isFalse();
  }

  @Test
  void aTypeNestedInASubclassIsASubclassToo() {
    Type nested = new Type("Nested", null);
    assertThat(
            AccessShape.isSubclass(
                nested, ROOT, t -> t == nested ? CHILD : null, Type::superclass, Type::name))
        .isTrue();
  }

  private static Path libraryOf(Type type) {
    return Path.of(type == OTHER_LIBRARY_PARENT ? "other.jar" : "lib.jar");
  }

  private static final Type OTHER_LIBRARY_PARENT = new Type("Foreign", null);
  private static final Type FOREIGN_CHILD = new Type("ForeignChild", OTHER_LIBRARY_PARENT);
  private static final Type LIBRARY_CHILD = new Type("LibraryChild", FOREIGN_CHILD);

  @Test
  void aSuperclassInTheLibraryOfTheDeclaredTypeIsOpenedWithIt() {
    assertThat(
            AccessShape.isSuperclassInLibrary(
                CHILD, ROOT, Type::superclass, Type::name, AccessShapeTest::libraryOf))
        .isTrue();
  }

  @Test
  void theDeclaredTypeAnUnrelatedTypeAndAMissingNameAreNotSuperclasses() {
    assertThat(
            AccessShape.isSuperclassInLibrary(
                CHILD, CHILD, Type::superclass, Type::name, AccessShapeTest::libraryOf))
        .isFalse();
    assertThat(
            AccessShape.isSuperclassInLibrary(
                CHILD, OTHER, Type::superclass, Type::name, AccessShapeTest::libraryOf))
        .isFalse();
    assertThat(
            AccessShape.isSuperclassInLibrary(
                CHILD, ROOT, Type::superclass, t -> null, AccessShapeTest::libraryOf))
        .isFalse();
  }

  @Test
  void theSuperclassesEndAtTheFirstOneInAnotherLibrary() {
    assertThat(
            AccessShape.isSuperclassInLibrary(
                LIBRARY_CHILD,
                FOREIGN_CHILD,
                Type::superclass,
                Type::name,
                AccessShapeTest::libraryOf))
        .isTrue();
    assertThat(
            AccessShape.isSuperclassInLibrary(
                LIBRARY_CHILD,
                OTHER_LIBRARY_PARENT,
                Type::superclass,
                Type::name,
                AccessShapeTest::libraryOf))
        .isFalse();
  }

  @Test
  void aDeclaredTypeWithoutAKnownLibraryHasNoSuperclassesInIt() {
    assertThat(
            AccessShape.isSuperclassInLibrary(CHILD, ROOT, Type::superclass, Type::name, t -> null))
        .isFalse();
  }

  @Test
  void theLibraryOfAClassFileIsTheDirectoryAboveItsPackageAndOfAJarTheJar() {
    assertThat(AccessShape.library(Path.of("/out/com/acme/Calc.class"), "com.acme.Calc"))
        .isEqualTo(Path.of("/out"));
    assertThat(AccessShape.library(Path.of("/src/Calc.java"), "Calc")).isEqualTo(Path.of("/src"));
    assertThat(AccessShape.library(Path.of("/libs/sdk.jar"), "com.acme.Calc"))
        .isEqualTo(Path.of("/libs/sdk.jar"));
    assertThat(AccessShape.library(Path.of("Calc.class"), "Calc")).isNull();
    assertThat(AccessShape.library(Path.of("/Calc.class"), "com.acme.Calc")).isNull();
    assertThat(AccessShape.library(null, "Calc")).isNull();
  }

  @Test
  void theOutermostTypeOfATopLevelTypeIsItself() {
    assertThat(AccessShape.outermost(ROOT, t -> null)).isEqualTo(ROOT);
  }

  @Test
  void theOutermostTypeOfANestedTypeIsTheTopLevelOne() {
    Type inner = new Type("Inner", null);
    Type middle = new Type("Middle", null);
    assertThat(AccessShape.outermost(inner, t -> t == inner ? middle : t == middle ? ROOT : null))
        .isEqualTo(ROOT);
  }

  @Test
  void matchesTellsWhetherAnyPatternMatchesTheName() {
    List<Pattern> patterns = List.of(Pattern.compile("foo.*"), Pattern.compile("bar"));

    assertThat(AccessShape.matches(patterns, "foobar")).isTrue();
    assertThat(AccessShape.matches(patterns, "bar")).isTrue();
    assertThat(AccessShape.matches(patterns, "baz")).isFalse();
    assertThat(AccessShape.matches(patterns, null)).isFalse();
  }
}
