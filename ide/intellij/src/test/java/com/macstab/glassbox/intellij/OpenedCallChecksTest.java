/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.Comparator;
import java.util.List;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.lang.annotation.HighlightSeverity;

/**
 * A call or creation of an opened member keeps the checks of any other call: IntelliJ skips them
 * for a target it finds inaccessible, and GlassBox hides only the access error.
 */
public class OpenedCallChecksTest extends GlassBoxTestCase {

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Loader {
          @GlassBox("why") private Loader(String path) throws java.io.IOException {}
          public Loader() {}
          @GlassBox("why") private void load() throws java.io.IOException {}
          public void open() throws java.io.IOException {}
          @GlassBox("why") private int twice(int x) { return x; }
          private void closed() throws java.io.IOException {}
        }
        """);
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox("why") static class Hidden {
            public void close(int x) throws java.io.IOException {}
            public static void stop(int x) {}
          }
          public static Hidden hidden() { return null; }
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
        "test/com/acme/other/LoaderTest.java",
        "package com.acme.other;\nimport com.acme.Loader;\nclass LoaderTest {\n" + body + "\n}\n");
  }

  public void testAnUnhandledExceptionOfAnOpenedMethodIsReportedAsForAPublicOne() {
    assertEquals(
        List.of(
            "open: Unhandled exception: java.io.IOException",
            "load: Unhandled exception: java.io.IOException"),
        testErrors("void use(Loader loader) { loader.open(); loader.load(); }"));
  }

  public void testAnExceptionOfAnOpenedMethodThatIsCaughtOrDeclaredIsClean() {
    assertEquals(
        List.of(),
        testErrors(
            """
            void caught(Loader loader) { try { loader.load(); } catch (java.io.IOException e) {} }
            void declared(Loader loader) throws java.io.IOException { loader.load(); }
            """));
  }

  public void testWrongArgumentsOfAnOpenedMethodAreReported() {
    List<String> errors = testErrors("int use(Loader loader) { return loader.twice(\"x\"); }");

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).startsWith("\"x\": "));
    assertTrue(errors.toString(), errors.get(0).contains("twice(int)"));
  }

  public void testAWrongArgumentCountOfAnOpenedMethodIsReported() {
    assertEquals(
        List.of(
            "(): Expected 1 argument but found 0", "(\"x\", 2): Expected 1 argument but found 2"),
        testErrors(
            "int none(Loader loader) { return loader.twice(); }\n"
                + "int two(Loader loader) { return loader.twice(\"x\", 2); }"));
  }

  public void testACorrectCallOfAnOpenedMethodIsClean() {
    assertEquals(
        List.of(),
        testErrors(
            "int use(Loader loader) { int[] created = new int[1]; return loader.twice(2); }"));
  }

  public void testACreationWithAnOpenedConstructorKeepsItsChecks() {
    List<String> errors =
        testErrors(
            """
            Object unhandled() { return new Loader("p"); }
            Object handled() throws java.io.IOException { return new Loader("p"); }
            Object wrong() throws java.io.IOException { return new Loader(1); }
            """);

    assertEquals(errors.toString(), 2, errors.size());
    assertEquals("Loader: Unhandled exception: java.io.IOException", errors.get(0));
    assertTrue(errors.toString(), errors.get(1).startsWith("1: "));
  }

  public void testAMethodSelectedThroughAnOpenedClassKeepsItsChecks() {
    List<String> errors =
        testErrors(
            """
            void wrong() throws Exception { com.acme.Calc.hidden().close("x"); }
            void unhandled() { com.acme.Calc.hidden().close(1); }
            void handled() throws java.io.IOException { com.acme.Calc.hidden().close(1); }
            void viaName() { com.acme.Calc.Hidden.stop("x"); }
            """);

    assertEquals(errors.toString(), 3, errors.size());
    assertTrue(errors.toString(), errors.get(0).startsWith("\"x\": "));
    assertEquals("close: Unhandled exception: java.io.IOException", errors.get(1));
    assertTrue(errors.toString(), errors.get(2).startsWith("\"x\": "));
  }

  public void testAMethodSelectedThroughAClosedClassKeepsOnlyItsAccessError() {
    myFixture.addClass(
        """
        package com.acme;
        public class Shut {
          static class Hidden { public void close(int x) {} }
          public static Hidden hidden() { return null; }
        }
        """);

    List<String> errors = testErrors("void use() { com.acme.Shut.hidden().close(\"x\"); }");

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).contains("Cannot access"));
  }

  public void testAClosedMethodOfAnOpenedClassKeepsOnlyItsAccessError() {
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Vault {
          @GlassBox("why") static class Hidden {
            private void shut(int x) throws java.io.IOException {}
            private Hidden(int x) throws java.io.IOException {}
          }
          public static Hidden hidden() { return null; }
        }
        """);

    List<String> errors =
        testErrors(
            """
            void call() { com.acme.Vault.hidden().shut("x"); }
            void reference() { Runnable r = com.acme.Vault.hidden()::shut; }
            """);

    assertEquals(errors.toString(), 2, errors.size());
    assertTrue(errors.toString(), errors.get(0).contains("private access"));
    assertTrue(errors.toString(), errors.get(1).contains("private access"));
  }

  public void testAnUnhandledExceptionOfAnOpenedMethodReferenceIsReported() {
    assertEquals(
        List.of("load: Unhandled exception: java.io.IOException"),
        testErrors("void method(Loader loader) { Runnable r = loader::load; }"));
  }

  public void testAnExceptionOfAnOpenedMethodReferenceThatTheTargetDeclaresIsClean() {
    assertEquals(
        List.of(),
        testErrors(
            """
            interface Task { void run() throws java.io.IOException; }
            void method(Loader loader) { Task task = loader::load; }
            void open(Loader loader) { Runnable r = loader::twice; }
            """
                .replace(
                    "Runnable r = loader::twice;",
                    "java.util.function.IntUnaryOperator r = loader::twice;")));
  }

  public void testAnUnhandledExceptionOfAMethodReferenceSelectedThroughAnOpenedClassIsReported() {
    assertEquals(
        List.of("close: Unhandled exception: java.io.IOException"),
        testErrors(
            "void use() { java.util.function.IntConsumer c = com.acme.Calc.hidden()::close; }"));
  }

  public void testAMethodReferenceToAClosedMethodKeepsOnlyItsAccessError() {
    List<String> errors = testErrors("void use(Loader loader) { Runnable r = loader::closed; }");

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).contains("private access"));
  }

  public void testAMethodReferenceToAnAccessibleMethodIsCheckedByIntelliJOnly() {
    assertEquals(
        List.of("open: Unhandled exception: java.io.IOException"),
        testErrors("void use(Loader loader) { Runnable r = loader::open; }"));
  }

  public void testACreationWithAClosedConstructorKeepsOnlyItsAccessError() {
    myFixture.addClass("package com.acme; public class Closed { private Closed(String path) {} }");

    List<String> errors = testErrors("Object use() { return new com.acme.Closed(1); }");

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).contains("private access"));
  }

  public void testAnUnresolvedMethodReferenceKeepsOnlyItsOwnError() {
    List<String> errors = testErrors("void use(Loader loader) { Runnable r = loader::missing; }");

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).startsWith("missing: Cannot resolve method"));
  }

  public void testMainCodeKeepsOnlyTheAccessErrorOfAMethodReference() {
    List<String> errors =
        errors(
            "com/acme/other/Main.java",
            "package com.acme.other;\nclass Main { Runnable use(com.acme.Loader loader) { return loader::load; } }");

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).contains("private access"));
  }

  public void testAnUnresolvedCallKeepsOnlyItsOwnError() {
    List<String> errors = testErrors("void use(Loader loader) { loader.missing(); }");

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).startsWith("missing: Cannot resolve method"));
  }

  public void testAClosedMethodKeepsOnlyItsAccessError() {
    List<String> errors = testErrors("void use(Loader loader) { loader.closed(); }");

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).contains("private access"));
  }

  public void testMainCodeKeepsOnlyItsAccessError() {
    List<String> errors =
        errors(
            "com/acme/other/Main.java",
            "package com.acme.other;\nclass Main { void use(com.acme.Loader loader) { loader.load(); } }");

    assertEquals(errors.toString(), 1, errors.size());
    assertTrue(errors.toString(), errors.get(0).contains("private access"));
  }
}
