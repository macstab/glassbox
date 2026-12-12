/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import com.macstab.glassbox.core.internal.SourceLocator;
import com.macstab.glassbox.rules.Declaration;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.SourceLocation;
import com.macstab.glassbox.rules.Visibility;

/**
 * Every finding about source code names the file and the line: of the {@code @GlassBox} that opens
 * the element, else of the element's declaration.
 */
class SourceLocationTest {

  private static final String CALC =
      """
      package com.acme;

      import com.macstab.glassbox.GlassBox;
      import java.util.List;

      @GlassBox(value = "exercised by the test", all = true)
      public class Calc {
        @GlassBox("exercised by the test")
        private int count;

        private Calc(String name) {}

        Calc() {}

        @Deprecated
        private <T> T apply(List<T> items, int[] ids, String... rest) { return null; }

        private void apply(int x) {}

        static class Nested {
          private void run() {}
        }

        class Inner {
          Inner(int x) {}
        }
      }

      class Helper {}
      """;

  @TempDir static Path dir;
  private static Path sources;
  private static Path classes;

  @BeforeAll
  static void compile() {
    classes = Fixtures.compile(dir.resolve("main"), 17, Map.of("com/acme/Calc.java", CALC));
    sources = dir.resolve("main/src");
  }

  @Test
  void locatesTypesFieldsConstructorsAndMethodsAtTheirDeclaration() {
    SourceLocator locator = locator(sources);

    assertThat(line(locator, type("com.acme.Calc"))).isEqualTo(7);
    assertThat(line(locator, member(ElementKind.FIELD, "com.acme.Calc", "count", "I")))
        .isEqualTo(9);
    assertThat(
            line(
                locator,
                member(
                    ElementKind.CONSTRUCTOR, "com.acme.Calc", "<init>", "(Ljava/lang/String;)V")))
        .isEqualTo(11);
    assertThat(line(locator, member(ElementKind.CONSTRUCTOR, "com.acme.Calc", "<init>", "()V")))
        .isEqualTo(13);
    assertThat(
            line(
                locator,
                member(
                    ElementKind.METHOD,
                    "com.acme.Calc",
                    "apply",
                    "(Ljava/util/List;[I[Ljava/lang/String;)Ljava/lang/Object;")))
        .isEqualTo(16);
    assertThat(line(locator, member(ElementKind.METHOD, "com.acme.Calc", "apply", "(I)V")))
        .isEqualTo(18);
  }

  @Test
  void locatesNestedTypesAndTheirMembers() {
    SourceLocator locator = locator(sources);

    assertThat(line(locator, type("com.acme.Calc$Nested"))).isEqualTo(20);
    assertThat(line(locator, member(ElementKind.METHOD, "com.acme.Calc$Nested", "run", "()V")))
        .isEqualTo(21);
    // The outer instance is a parameter of the constructor in the class file, not in the source.
    assertThat(
            line(
                locator,
                member(
                    ElementKind.CONSTRUCTOR,
                    "com.acme.Calc$Inner",
                    "<init>",
                    "(Lcom/acme/Calc;I)V")))
        .isEqualTo(25);
  }

  @Test
  void anImplicitMemberIsAtItsType() {
    assertThat(
            line(
                locator(sources),
                member(ElementKind.CONSTRUCTOR, "com.acme.Calc$Nested", "<init>", "()V")))
        .isEqualTo(20);
  }

  @Test
  void aTypeInTheFileOfAnotherTypeIsFoundThroughItsSourceFileAttribute() {
    assertThat(locator(sources).locate(type("com.acme.Helper")))
        .contains(new SourceLocation(sources.resolve("com/acme/Calc.java").toString(), 29));
  }

  @Test
  void withoutTheSourceNothingIsLocated(@TempDir Path empty) {
    assertThat(locator(empty).locate(type("com.acme.Calc"))).isEmpty();
    assertThat(new SourceLocator(List.of(), name -> null).locate(type("com.acme.Calc"))).isEmpty();
  }

  @Test
  void aSourceThatIsNotJavaIsLocatedWithoutLine(@TempDir Path kotlin) throws Exception {
    Path file = Files.createDirectories(kotlin.resolve("com/acme")).resolve("Calc.kt");
    Files.writeString(file, "class Calc\n");
    ClassWriter writer = new ClassWriter(0);
    writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/acme/Calc", null, "java/lang/Object", null);
    writer.visitSource("Calc.kt", null);
    writer.visitEnd();
    byte[] bytes = writer.toByteArray();

    assertThat(new SourceLocator(List.of(kotlin), name -> bytes).locate(type("com.acme.Calc")))
        .contains(new SourceLocation(file.toString(), 0));
  }

  @Test
  void theTransformerReportsTheOpenedMethodAtItsAnnotationAndTheOverridingSubclassAtItsDeclaration(
      @TempDir Path work) {
    Path main =
        Fixtures.compile(
            work.resolve("main"),
            17,
            Map.of(
                "com/acme/A.java",
                """
                package com.acme;

                import com.macstab.glassbox.GlassBox;

                public class A {
                  @GlassBox("exercised by the test")
                  private String m() { return "A"; }

                  public String call() { return m(); }
                }
                """,
                "com/acme/B.java",
                """
                package com.acme;

                public class B extends A {
                  public String m() { return "B"; }
                }
                """));
    Path src = work.resolve("main/src");

    Report report =
        GlassBoxTransformer.transform(
            main, work.resolve("out"), Options.defaults().withSourceRoots(List.of(src)));

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0301);
          assertThat(d.location())
              .isEqualTo(new SourceLocation(src.resolve("com/acme/A.java").toString(), 6));
          assertThat(d.message())
              .contains(
                  "com.acme.B declares the same method (" + src.resolve("com/acme/B.java") + ":4)");
          assertThat(d.format()).startsWith(src.resolve("com/acme/A.java") + ":6: [GB0301] ");
        });
    assertThat(report.toJson())
        .contains(
            "\"file\": \"" + src.resolve("com/acme/A.java").toString().replace("\\", "\\\\") + "\"")
        .contains("\"line\": 6");

    Report withoutSources =
        GlassBoxTransformer.transform(main, work.resolve("out"), Options.defaults());

    assertThat(withoutSources.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.location()).isNull();
          assertThat(d.message()).contains("com.acme.B declares the same method and");
          assertThat(d.format()).startsWith("[GB0301] ");
        });
  }

  @Test
  void libraryFindingsPointAtTheGlassBoxForDeclaration(@TempDir Path work) {
    Path testSources = work.resolve("test-src");
    Declaration typo =
        new Declaration(
            "com.acme.CalcTest",
            "com.acme.Calc",
            Map.of("reason", "exercised by the test", "methods", List.of("rest")),
            "com/acme/CalcTest.java",
            7);

    LibraryReport report =
        LibraryTransformer.transform(
            List.of(typo),
            List.of(classes),
            List.of(),
            work.resolve("out"),
            Options.defaults().withSourceRoots(List.of(testSources)));

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0203);
          // The test source is not on disk here: the location stays relative to its root.
          assertThat(d.location()).isEqualTo(new SourceLocation("com/acme/CalcTest.java", 7));
        });
  }

  @Test
  void aLibraryFindingPointsAtTheDeclarationItIsAbout(@TempDir Path work) {
    Declaration valid =
        new Declaration(
            "com.acme.CalcTest",
            "com.acme.Calc",
            Map.of("reason", "exercised by the test"),
            "com/acme/CalcTest.java",
            5);
    Declaration typo =
        new Declaration(
            "com.acme.TypoTest",
            "com.acme.Calc",
            Map.of("reason", "exercised by the test", "methods", List.of("rest")),
            "com/acme/TypoTest.java",
            9);

    LibraryReport report =
        LibraryTransformer.transform(
            List.of(valid, typo),
            List.of(classes),
            List.of(),
            work.resolve("out"),
            Options.defaults());

    assertThat(report.diagnostics())
        .singleElement()
        .extracting(d -> d.location())
        .isEqualTo(new SourceLocation("com/acme/TypoTest.java", 9));
  }

  @Test
  void libraryFindingsNameTheTestSourceFileWhenItExists(@TempDir Path work) throws Exception {
    Path testSources = work.resolve("test-src");
    Path test = Files.createDirectories(testSources.resolve("com/acme")).resolve("CalcTest.java");
    Files.writeString(test, "// the declaring test\n");
    Declaration unknown =
        new Declaration(
            "com.acme.CalcTest",
            "com.acme.Missing",
            Map.of("reason", "exercised by the test"),
            "com/acme/CalcTest.java",
            3);

    LibraryReport report =
        LibraryTransformer.transform(
            List.of(unknown),
            List.of(classes),
            List.of(),
            work.resolve("out"),
            Options.defaults().withSourceRoots(List.of(testSources)));

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0204);
          assertThat(d.location()).isEqualTo(new SourceLocation(test.toString(), 3));
        });
    assertThat(report.toJson()).contains("\"line\": 3");
  }

  private SourceLocator locator(Path root) {
    return new SourceLocator(
        List.of(root),
        internalName -> {
          try {
            Path file = classes.resolve(internalName + ".class");
            return Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
          } catch (IOException e) {
            throw new UncheckedIOException(e);
          }
        });
  }

  private static final String SHAPES =
      """
      package com.acme;

      @java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE)
      @interface Nn {}

      public class Shapes<T> {
        private int size;

        Shapes(int capacity) {}

        void put(T item) {}

        void log(int level) {}

        void log(String message) {}

        void names(String @Nn [] names) {}

        void qualified(java.lang.String name) {}

        enum Color {
          RED(1);

          Color(int rgb) {}
        }
      }
      """;

  /**
   * Locates in a source tree of its own, with no class files: the file name comes from the type.
   */
  private static Optional<SourceLocation> locateInSource(
      Path root, String relative, String source, ElementInfo element) throws Exception {
    Path file = root.resolve(relative);
    Files.createDirectories(file.getParent());
    Files.writeString(file, source);
    return new SourceLocator(List.of(root), name -> null).locate(element);
  }

  @Test
  void aTypeParameterOfTheClassMatchesItsErasedBoundInAMethodDescriptor(@TempDir Path root)
      throws Exception {
    assertThat(
            locateInSource(
                root,
                "com/acme/Shapes.java",
                SHAPES,
                member(ElementKind.METHOD, "com.acme.Shapes", "put", "(Ljava/lang/Object;)V")))
        .contains(new SourceLocation(root.resolve("com/acme/Shapes.java").toString(), 11));
  }

  @Test
  void anOverloadIsToldApartByItsParameterTypes(@TempDir Path root) throws Exception {
    assertThat(
            locateInSource(
                root,
                "com/acme/Shapes.java",
                SHAPES,
                member(ElementKind.METHOD, "com.acme.Shapes", "log", "(Ljava/lang/String;)V")))
        .get()
        .extracting(SourceLocation::line)
        .isEqualTo(15L);
  }

  @Test
  void arrayAnnotatedAndQualifiedParameterTypesAreMatchedByTheirSimpleNames(@TempDir Path root)
      throws Exception {
    SourceLocator locator = writeAndLocator(root, "com/acme/Shapes.java", SHAPES);

    assertThat(
            locator.locate(
                member(ElementKind.METHOD, "com.acme.Shapes", "names", "([Ljava/lang/String;)V")))
        .get()
        .extracting(SourceLocation::line)
        .isEqualTo(17L);
    assertThat(
            locator.locate(
                member(
                    ElementKind.METHOD, "com.acme.Shapes", "qualified", "(Ljava/lang/String;)V")))
        .get()
        .extracting(SourceLocation::line)
        .isEqualTo(19L);
  }

  @Test
  void anEnumConstructorIsFoundThroughTheNameAndOrdinalTheClassFileAddsInFront(@TempDir Path root)
      throws Exception {
    SourceLocator locator = writeAndLocator(root, "com/acme/Shapes.java", SHAPES);

    assertThat(
            locator.locate(
                member(
                    ElementKind.CONSTRUCTOR,
                    "com.acme.Shapes$Color",
                    "<init>",
                    "(Ljava/lang/String;II)V")))
        .get()
        .extracting(SourceLocation::line)
        .isEqualTo(24L);
  }

  @Test
  void aMemberTheSourceDoesNotDeclareIsLocatedAtItsType(@TempDir Path root) throws Exception {
    SourceLocator locator = writeAndLocator(root, "com/acme/Shapes.java", SHAPES);
    long typeLine = 6;

    // A constructor whose parameters match no declared one, and a field that does not exist.
    assertThat(
            locator.locate(
                member(
                    ElementKind.CONSTRUCTOR, "com.acme.Shapes", "<init>", "(Ljava/lang/String;)V")))
        .get()
        .extracting(SourceLocation::line)
        .isEqualTo(typeLine);
    assertThat(locator.locate(member(ElementKind.FIELD, "com.acme.Shapes", "ghost", "I")))
        .get()
        .extracting(SourceLocation::line)
        .isEqualTo(typeLine);
    assertThat(locator.locate(member(ElementKind.FIELD, "com.acme.Shapes", "size", "I")))
        .get()
        .extracting(SourceLocation::line)
        .isEqualTo(7L);
  }

  @Test
  void aNestedTypeTheSourceDoesNotDeclareIsLocatedAtItsOutermostDeclaredType(@TempDir Path root)
      throws Exception {
    SourceLocator locator = writeAndLocator(root, "com/acme/Shapes.java", SHAPES);

    assertThat(locator.locate(member(ElementKind.METHOD, "com.acme.Shapes$Hidden", "run", "()V")))
        .get()
        .extracting(SourceLocation::line)
        .isEqualTo(6L);
  }

  @Test
  void aFileThatDeclaresNoTypeOfThatNameIsLocatedWithoutLine(@TempDir Path root) throws Exception {
    Path file = root.resolve("com/acme/Ghost.java");
    Files.createDirectories(file.getParent());
    Files.writeString(file, "package com.acme;\nclass Other {}\n");

    assertThat(new SourceLocator(List.of(root), name -> null).locate(type("com.acme.Ghost")))
        .contains(new SourceLocation(file.toString(), 0));
  }

  @Test
  void aTypeInTheDefaultPackageIsLocatedAtTheRootOfASourceDirectory(@TempDir Path root)
      throws Exception {
    Path file = root.resolve("Top.java");
    Files.writeString(file, "public class Top {\n  void run() {}\n}\n");
    SourceLocator locator = new SourceLocator(List.of(root), name -> null);

    assertThat(locator.locate(member(ElementKind.METHOD, "Top", "run", "()V")))
        .contains(new SourceLocation(file.toString(), 2));
  }

  @Test
  void aSourceThatCannotBeReadIsLocatedWithoutLine(@TempDir Path root) throws Exception {
    Path file = root.resolve("com/acme/Locked.java");
    Files.createDirectories(file.getParent());
    Files.writeString(file, "package com.acme;\nclass Locked {}\n");
    assumeTrue(
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix"),
        "no POSIX permissions on this file system");
    Set<PosixFilePermission> before = Files.getPosixFilePermissions(file);
    Files.setPosixFilePermissions(file, Set.of());
    try {
      assumeTrue(!Files.isReadable(file), "permissions do not bind this user (root?)");

      assertThat(new SourceLocator(List.of(root), name -> null).locate(type("com.acme.Locked")))
          .contains(new SourceLocation(file.toString(), 0));
    } finally {
      Files.setPosixFilePermissions(file, before);
    }
  }

  private static final String OPENING =
      """
      package com.acme;

      import com.macstab.glassbox.GlassBox;

      @GlassBox(
          value = "exercised by the test",
          methods = true,
          types = true)
      public class Opening {
        @GlassBox("exercised by the test")
        private int own;

        private int plain;

        @com.macstab.glassbox.GlassBox("exercised by the test")
        private Opening(String name) {}

        private void viaType() {}

        @GlassBox("exercised by the test")
        static class Nested {
          private void inNested() {}
        }

        static class Plain {
          private void deeper() {}
        }

        @GlassBox(value = "exercised by the test", fields = true)
        static class Fields {
          private int f;
          private void m() {}
        }
      }
      """;

  private static long opening(SourceLocator locator, ElementInfo element) {
    return locator.locate(element).orElseThrow().line();
  }

  @Test
  void anElementWithItsOwnGlassBoxIsLocatedAtThatAnnotation(@TempDir Path root) throws Exception {
    SourceLocator locator = writeAndLocator(root, "com/acme/Opening.java", OPENING);

    // The annotation of the type starts on line 5 and spans four lines.
    assertThat(opening(locator, type("com.acme.Opening"))).isEqualTo(5);
    assertThat(opening(locator, member(ElementKind.FIELD, "com.acme.Opening", "own", "I")))
        .isEqualTo(10);
    assertThat(
            opening(
                locator,
                member(
                    ElementKind.CONSTRUCTOR,
                    "com.acme.Opening",
                    "<init>",
                    "(Ljava/lang/String;)V")))
        .isEqualTo(15);
    assertThat(opening(locator, type("com.acme.Opening$Nested"))).isEqualTo(20);
  }

  @Test
  void anElementOpenedByASelectionOfItsTypeIsLocatedAtTheAnnotationOfThatType(@TempDir Path root)
      throws Exception {
    SourceLocator locator = writeAndLocator(root, "com/acme/Opening.java", OPENING);

    assertThat(opening(locator, member(ElementKind.METHOD, "com.acme.Opening", "viaType", "()V")))
        .isEqualTo(5);
    // A selection is not recursive: it opens the declared members and the direct nested types of
    // its own type. The nested type here has a @GlassBox that selects nothing, so the method is
    // not opened by Opening's selection and stays at its declaration.
    assertThat(
            opening(
                locator, member(ElementKind.METHOD, "com.acme.Opening$Nested", "inNested", "()V")))
        .isEqualTo(22);
    // A direct nested type is opened by the selection of its outer type.
    assertThat(opening(locator, type("com.acme.Opening$Plain"))).isEqualTo(5);
    // Its member is not.
    assertThat(
            opening(locator, member(ElementKind.METHOD, "com.acme.Opening$Plain", "deeper", "()V")))
        .isEqualTo(26);
    // The selection of the nearest type covers a field; its methods are not selected, and the
    // outer type's selection does not reach them.
    assertThat(opening(locator, member(ElementKind.FIELD, "com.acme.Opening$Fields", "f", "I")))
        .isEqualTo(29);
    assertThat(opening(locator, member(ElementKind.METHOD, "com.acme.Opening$Fields", "m", "()V")))
        .isEqualTo(32);
  }

  @Test
  void aTypeTwoLevelsBelowASelectingTypeIsNotOpenedByIt(@TempDir Path root) throws Exception {
    SourceLocator locator =
        writeAndLocator(
            root,
            "com/acme/Deep.java",
            """
            package com.acme;

            import com.macstab.glassbox.GlassBox;

            @GlassBox(value = "exercised by the test", all = true)
            class Deep {
              static class Mid {
                static class Low {}
              }
            }
            """);

    assertThat(opening(locator, type("com.acme.Deep$Mid"))).isEqualTo(5);
    assertThat(opening(locator, type("com.acme.Deep$Mid$Low"))).isEqualTo(8);
  }

  @Test
  void anOverloadOfAGenericClassIsLocatedByItsExactDescriptorBeforeATypeVariable(@TempDir Path root)
      throws Exception {
    SourceLocator locator =
        writeAndLocator(
            root,
            "com/acme/Box.java",
            """
            package com.acme;

            class Box<T> {
              void put(T item) {}
              void put(String s) {}
            }
            """);

    assertThat(
            opening(
                locator,
                member(ElementKind.METHOD, "com.acme.Box", "put", "(Ljava/lang/String;)V")))
        .isEqualTo(5);
    assertThat(
            opening(
                locator,
                member(ElementKind.METHOD, "com.acme.Box", "put", "(Ljava/lang/Object;)V")))
        .isEqualTo(4);
  }

  @Test
  void aConstructorWithImplicitLeadingParametersIsMatchedOnlyWhereTheCompilerAddsThem(
      @TempDir Path root) throws Exception {
    SourceLocator locator =
        writeAndLocator(
            root,
            "com/acme/Shapes.java",
            """
            package com.acme;

            public class Shapes {
              private record R(int x, int y) {
                R(int y) { this(0, y); }
              }
              record C(int a) {
                C {}
              }
              enum E {
                A;
                private E() {}
              }
              class In {
                In(int v) {}
              }
            }
            """);

    // The implicit canonical constructor of a record is at the record, not at another constructor
    // that happens to have a parameter list that is a suffix of it.
    assertThat(
            opening(
                locator, member(ElementKind.CONSTRUCTOR, "com.acme.Shapes$R", "<init>", "(II)V")))
        .isEqualTo(4);
    assertThat(
            opening(
                locator, member(ElementKind.CONSTRUCTOR, "com.acme.Shapes$R", "<init>", "(I)V")))
        .isEqualTo(5);
    // A compact constructor is the canonical one.
    assertThat(
            opening(
                locator, member(ElementKind.CONSTRUCTOR, "com.acme.Shapes$C", "<init>", "(I)V")))
        .isEqualTo(8);
    // An enum constructor gets the name and ordinal, an inner class its outer instance.
    assertThat(
            opening(
                locator,
                member(
                    ElementKind.CONSTRUCTOR,
                    "com.acme.Shapes$E",
                    "<init>",
                    "(Ljava/lang/String;I)V")))
        .isEqualTo(12);
    assertThat(
            opening(
                locator,
                member(
                    ElementKind.CONSTRUCTOR,
                    "com.acme.Shapes$In",
                    "<init>",
                    "(Lcom/acme/Shapes;I)V")))
        .isEqualTo(15);
  }

  @Test
  void anElementNoGlassBoxInTheSourceOpensKeepsItsDeclarationLine(@TempDir Path root)
      throws Exception {
    SourceLocator locator = writeAndLocator(root, "com/acme/Opening.java", OPENING);

    // The selections of the type are of other kinds.
    assertThat(opening(locator, member(ElementKind.FIELD, "com.acme.Opening", "plain", "I")))
        .isEqualTo(13);
    // An implicit member is at its type.
    assertThat(
            opening(
                locator,
                member(ElementKind.CONSTRUCTOR, "com.acme.Opening$Plain", "<init>", "()V")))
        .isEqualTo(25);
  }

  @Test
  void aNamedCounterpartIsLocatedAtItsDeclarationEvenIfAnAnnotationOpensIt(@TempDir Path root)
      throws Exception {
    SourceLocator locator = writeAndLocator(root, "com/acme/Opening.java", OPENING);

    assertThat(
            locator
                .locateDeclaration(member(ElementKind.METHOD, "com.acme.Opening", "viaType", "()V"))
                .orElseThrow()
                .line())
        .isEqualTo(18);
  }

  private static SourceLocator writeAndLocator(Path root, String relative, String source)
      throws Exception {
    Path file = root.resolve(relative);
    Files.createDirectories(file.getParent());
    Files.writeString(file, source);
    return new SourceLocator(List.of(root), name -> null);
  }

  private static long line(SourceLocator locator, ElementInfo element) {
    SourceLocation location = locator.locateDeclaration(element).orElseThrow();
    assertThat(location.file()).isEqualTo(sources.resolve("com/acme/Calc.java").toString());
    return location.line();
  }

  private static ElementInfo type(String binaryName) {
    return new ElementInfo(
        ElementKind.CLASS,
        binaryName,
        binaryName.substring(binaryName.lastIndexOf('.') + 1),
        "",
        Visibility.PUBLIC,
        null,
        Set.of());
  }

  private static ElementInfo member(
      ElementKind kind, String owner, String name, String descriptor) {
    return new ElementInfo(
        kind, owner, name, descriptor, Visibility.PRIVATE, ElementKind.CLASS, Set.of());
  }
}
