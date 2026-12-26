/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.Comparator;
import java.util.List;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.lang.annotation.HighlightSeverity;

/**
 * A constructor reference such as {@code Function<String, Client> f = Client::new} resolves to the
 * opened private constructor, as in the build; IntelliJ reports it as unresolved when a public
 * overload does not fit, because it drops the inaccessible constructors first. A closed constructor
 * and main code keep the error.
 */
public class ConstructorReferenceTest extends GlassBoxTestCase {

  private static final String UNRESOLVED = "Cannot resolve constructor";

  @Override
  protected boolean usesLibrary() {
    return true;
  }

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Maker {
          public Maker() {}
          @GlassBox("why") private Maker(String name) {}
          private Maker(int size) {}
          @GlassBox("why") private Maker(String a, String b) {}
        }
        """);
  }

  /** The errors of a source as "highlighted text: description", in source order. */
  private List<String> errors(String path, String text) {
    myFixture.addFileToProject(path, text);
    myFixture.configureFromTempProjectFile(path);
    String document = myFixture.getEditor().getDocument().getText();
    return myFixture.doHighlighting(HighlightSeverity.ERROR).stream()
        .sorted(Comparator.comparingInt(HighlightInfo::getStartOffset))
        .map(i ->
            document.substring(i.getStartOffset(), i.getEndOffset()) + ": " + i.getDescription())
        .toList();
  }

  private List<String> testErrors(String body) {
    return errors(
        "test/com/acme/other/MakerTest.java",
        "package com.acme.other;\nimport com.acme.Maker;\nclass MakerTest {\n" + body + "\n}\n");
  }

  public void testAReferenceToAnOpenedPrivateConstructorIsClean() {
    assertEquals(
        List.of(),
        testErrors(
            """
            java.util.function.Function<String, Maker> one = Maker::new;
            java.util.function.BiFunction<String, String, Maker> two = Maker::new;
            java.util.function.Supplier<Maker> none = Maker::new;
            """));
  }

  public void testAReferenceToAClosedPrivateConstructorKeepsItsError() {
    List<String> errors = testErrors("java.util.function.IntFunction<Maker> size = Maker::new;");

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).contains(UNRESOLVED));
  }

  public void testAReferenceThatNoConstructorFitsKeepsItsError() {
    List<String> errors =
        testErrors(
            "java.util.function.Function<Long, Maker> wrong = Maker::new;\n"
                + "java.util.function.Function<Integer, Maker> boxed = Maker::new;");

    assertEquals(errors.toString(), 2, errors.size());
    assertTrue(errors.toString(), errors.get(0).contains(UNRESOLVED));
  }

  public void testAReferenceWhoseResultIsAnotherTypeKeepsItsError() {
    List<String> errors =
        testErrors("java.util.function.Function<String, Integer> other = Maker::new;");

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).contains(UNRESOLVED));
  }

  public void testAReferenceToAnOpenedConstructorWithoutAResultIsClean() {
    assertEquals(
        List.of(), testErrors("java.util.function.Consumer<String> consumer = Maker::new;"));
  }

  public void testAnOpenedVarargsConstructorTakesNoneOrManyArguments() {
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Spread {
          public Spread(int size) {}
          @GlassBox("why") private Spread(String first, String... more) {}
        }
        """);

    assertEquals(
        List.of(),
        testErrors(
            """
            interface Two { Object make(String a, String b); }
            interface Three { Object make(String a, String b, String c); }
            java.util.function.Function<String, com.acme.Spread> one = com.acme.Spread::new;
            Two two = com.acme.Spread::new;
            Three three = com.acme.Spread::new;
            """));
  }

  public void testAVarargsConstructorThatTheArgumentsDoNotFitKeepsItsError() {
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Spread {
          public Spread(int size) {}
          @GlassBox("why") private Spread(String first, String... more) {}
        }
        """);

    List<String> errors =
        testErrors(
            """
            interface None { Object make(); }
            interface Mixed { Object make(String a, Long b); }
            None none = com.acme.Spread::new;
            Mixed mixed = com.acme.Spread::new;
            """);

    assertEquals(errors.toString(), 2, errors.size());
  }

  private void addThrower() {
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Thrower {
          public Thrower() {}
          @GlassBox("why") private Thrower(String path) throws java.io.IOException {}
        }
        """);
  }

  public void testAnExceptionOfAnOpenedConstructorTheInterfaceDeclaresIsClean() {
    addThrower();

    assertEquals(
        List.of(),
        testErrors(
            """
            interface Task { Object make(String path) throws java.io.IOException; }
            interface Wide { Object make(String path) throws Exception; }
            Task task = com.acme.Thrower::new;
            Wide wide = com.acme.Thrower::new;
            """));
  }

  public void testAnExceptionOfAnOpenedConstructorTheInterfaceDoesNotDeclareIsReported() {
    addThrower();

    assertEquals(
        List.of("new: Unhandled exception: java.io.IOException"),
        testErrors("java.util.function.Function<String, Object> make = com.acme.Thrower::new;"));
  }

  public void testAnUncheckedExceptionOfAnOpenedConstructorIsNotReported() {
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Quiet {
          public Quiet() {}
          @GlassBox("why") private Quiet(String path) throws IllegalStateException {}
        }
        """);

    assertEquals(
        List.of(),
        testErrors("java.util.function.Function<String, Object> make = com.acme.Quiet::new;"));
  }

  public void testMainCodeKeepsTheErrorOfAReferenceToAnOpenedConstructor() {
    List<String> errors =
        errors(
            "com/acme/other/Main.java",
            """
            package com.acme.other;
            import com.acme.Maker;
            class Main { java.util.function.Function<String, Maker> one = Maker::new; }
            """);

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).contains(UNRESOLVED));
  }

  public void testAReferenceToAConstructorThatTheRulesRefuseThisTestClassKeepsItsError() {
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Narrow {
          public Narrow() {}
          @GlassBox(value = "why", testClasses = "Other") private Narrow(String name) {}
        }
        """);

    List<String> errors =
        testErrors(
            "java.util.function.Function<String, com.acme.Narrow> one = com.acme.Narrow::new;");

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).contains(UNRESOLVED));
  }

  public void testAClassLevelGlassBoxOpensTheConstructorsOfAReference() {
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        @GlassBox(value = "why", constructors = true)
        public class Typed {
          public Typed() {}
          private Typed(String name) {}
        }
        """);

    assertEquals(
        List.of(),
        testErrors(
            "java.util.function.Function<String, com.acme.Typed> one = com.acme.Typed::new;"));
  }

  public void testAGlassBoxForOpensTheConstructorsOfALibraryClassForAReference() {
    List<String> errors =
        errors(
            "test/com/acme/other/ClientTest.java",
            """
            package com.acme.other;
            import com.acme.sdk.Client;
            import com.macstab.glassbox.api.GlassBoxFor;
            class ClientTest {
              @GlassBoxFor(constructors = "[(]java.lang.String[)]", reason = "why") Client client;
              java.util.function.Function<String, Client> opened = Client::new;
            }
            """);

    assertEquals(List.of(), errors);
  }

  public void testAGlassBoxForThatNamesAnotherConstructorKeepsTheError() {
    List<String> errors =
        errors(
            "test/com/acme/other/ClientTest.java",
            """
            package com.acme.other;
            import com.acme.sdk.Client;
            import com.macstab.glassbox.api.GlassBoxFor;
            class ClientTest {
              @GlassBoxFor(constructors = "[(]int[)]", reason = "why") Client client;
              java.util.function.Function<String, Client> closed = Client::new;
            }
            """);

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).contains(UNRESOLVED));
  }
}
