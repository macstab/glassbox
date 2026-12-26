/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.Comparator;
import java.util.List;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.lang.annotation.HighlightSeverity;

/**
 * A method reference resolves to the opened private method that fits, as in the build; IntelliJ
 * drops the inaccessible overloads first and reports the reference when no public one fits. A
 * closed method and main code keep the error, and an opened method keeps its checked exceptions.
 */
public class MethodReferenceTest extends GlassBoxTestCase {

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
        public class Fac {
          public static Object make(int size) { return null; }
          @GlassBox("why") private static Object make(String name) { return null; }
          private static Object make(boolean flag) { return null; }
          public Object run(int size) { return null; }
          @GlassBox("why") private Object run(String name) { return null; }
          private Object run(boolean flag) { return null; }
          public Object many(int size) { return null; }
          @GlassBox("why") private Object many(String first, String... more) { return null; }
          public Object risky(int size) { return null; }
          @GlassBox("why") private Object risky(String path) throws java.io.IOException { return null; }
          public Object text(int size) { return null; }
          @GlassBox("why") private String text(String name) { return null; }
          public Object quiet(int size) { return null; }
          @GlassBox("why") private void quiet(String name) {}
          public Object narrow(int size) { return null; }
          @GlassBox(value = "why", testClasses = "Other") private Object narrow(String name) { return null; }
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

  private int sources;

  private List<String> testErrors(String body) {
    String name = "FacTest" + sources++;
    return errors(
        "test/com/acme/other/" + name + ".java",
        "package com.acme.other;\nimport com.acme.Fac;\nclass " + name + " {\n" + body + "\n}\n");
  }

  public void testAReferenceToAnOpenedStaticMethodIsClean() {
    assertEquals(
        List.of(), testErrors("java.util.function.Function<String, Object> make = Fac::make;"));
  }

  public void testAReferenceToAnOpenedInstanceMethodIsCleanWithTheReceiverAsFirstParameter() {
    assertEquals(
        List.of(),
        testErrors("java.util.function.BiFunction<Fac, String, Object> run = Fac::run;"));
  }

  public void testAReferenceToAnOpenedInstanceMethodIsCleanThroughAnExpression() {
    assertEquals(
        List.of(),
        testErrors(
            "java.util.function.Function<String, Object> run(Fac fac) { return fac::run; }"));
  }

  public void testAClosedMethodKeepsItsError() {
    List<String> errors =
        testErrors(
            """
            java.util.function.Function<Boolean, Object> make = Fac::make;
            java.util.function.BiFunction<Fac, Boolean, Object> run = Fac::run;
            """);

    assertEquals(errors.toString(), 2, errors.size());
  }

  public void testAReferenceThatNoMethodFitsKeepsItsError() {
    List<String> errors =
        testErrors(
            """
            java.util.function.Function<Long, Object> make = Fac::make;
            java.util.function.Function<String, Object> run = Fac::run;
            java.util.function.Supplier<Object> none = Fac::make;
            """);

    assertEquals(errors.toString(), 3, errors.size());
  }

  public void testAStaticReferenceThroughAnExpressionKeepsItsError() {
    assertFalse(
        testErrors(
                "java.util.function.Function<String, Object> make(Fac fac) { return fac::make; }")
            .isEmpty());
  }

  public void testAnOpenedVarargsMethodTakesNoneOrManyArguments() {
    assertEquals(
        List.of(),
        testErrors(
            """
            interface Two { Object call(Fac fac, String a); }
            interface Three { Object call(Fac fac, String a, String b); }
            interface Four { Object call(Fac fac, String a, String b, String c); }
            Two two = Fac::many;
            Three three = Fac::many;
            Four four = Fac::many;
            """));
  }

  public void testAVarargsMethodThatTheArgumentsDoNotFitKeepsItsError() {
    List<String> errors =
        testErrors(
            """
            interface None { Object call(Fac fac); }
            interface Mixed { Object call(Fac fac, String a, Long b); }
            None none = Fac::many;
            Mixed mixed = Fac::many;
            """);

    assertEquals(errors.toString(), 2, errors.size());
  }

  public void testAnExceptionOfAnOpenedMethodTheInterfaceDeclaresIsClean() {
    assertEquals(
        List.of(),
        testErrors(
            """
            interface Task { Object call(Fac fac, String path) throws java.io.IOException; }
            Task task = Fac::risky;
            """));
  }

  public void testAnExceptionOfAnOpenedMethodTheInterfaceDoesNotDeclareIsReported() {
    assertEquals(
        List.of("risky: Unhandled exception: java.io.IOException"),
        testErrors("java.util.function.BiFunction<Fac, String, Object> call = Fac::risky;"));
  }

  public void testAResultOfAnotherTypeKeepsTheError() {
    assertFalse(
        testErrors("java.util.function.BiFunction<Fac, String, Integer> text = Fac::text;")
            .isEmpty());
    assertEquals(
        List.of(),
        testErrors("java.util.function.BiFunction<Fac, String, CharSequence> text = Fac::text;"));
  }

  public void testAMethodThatTheRulesRefuseThisTestClassKeepsItsError() {
    assertFalse(
        testErrors("java.util.function.BiFunction<Fac, String, Object> narrow = Fac::narrow;")
            .isEmpty());
  }

  public void testMainCodeKeepsTheErrorOfAReferenceToAnOpenedMethod() {
    List<String> errors =
        errors(
            "com/acme/other/Main.java",
            """
            package com.acme.other;
            import com.acme.Fac;
            class Main { java.util.function.Function<String, Object> make = Fac::make; }
            """);

    assertFalse(errors.toString(), errors.isEmpty());
  }

  public void testAGlassBoxForOpensAMethodOfALibraryClassForAReference() {
    assertEquals(
        List.of(),
        errors(
            "test/com/acme/other/ClientTest.java",
            """
            package com.acme.other;
            import com.acme.sdk.Client;
            import com.macstab.glassbox.api.GlassBoxFor;
            class ClientTest {
              @GlassBoxFor(methods = "version", reason = "why") Client client;
              java.util.function.Supplier<String> version = Client::version;
            }
            """));
  }

  public void testAReferenceWithoutAFunctionalInterfaceOrAClassKeepsItsOwnError() {
    List<String> errors =
        testErrors(
            """
            Object plain = Fac::make;
            java.util.function.Function<String, Object> missing = Missing::make;
            """);

    assertEquals(errors.toString(), 2, errors.size());
  }

  public void testAnInstanceMethodReferencedWithoutAReceiverKeepsItsError() {
    List<String> errors =
        testErrors(
            """
            java.util.function.Supplier<Object> none = Fac::run;
            java.util.function.BiFunction<String, String, Object> other = Fac::run;
            """);

    assertEquals(errors.toString(), 2, errors.size());
  }

  public void testAVoidMethodFitsOnlyAFunctionWithoutAResult() {
    assertEquals(
        List.of(), testErrors("java.util.function.BiConsumer<Fac, String> quiet = Fac::quiet;"));
    assertFalse(
        testErrors("java.util.function.BiFunction<Fac, String, Object> quiet = Fac::quiet;")
            .isEmpty());
  }
}
