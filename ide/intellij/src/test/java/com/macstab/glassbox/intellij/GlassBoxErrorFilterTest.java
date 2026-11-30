/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;

/** Highlighting of test code against the real IntelliJ Java checks, with the filter installed. */
public class GlassBoxErrorFilterTest extends LightJavaCodeInsightFixtureTestCase {

  private VirtualFile testRoot;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.addClass(
        """
        package com.macstab.glassbox;
        public @interface GlassBox {
          String PACKAGE = "package";
          String value() default "";
          String visibility() default "public";
          boolean all() default false;
          boolean fields() default false;
          boolean methods() default false;
          boolean unseal() default false;
          String[] testClasses() default {};
          String[] allow() default {};
        }
        """);
    myFixture.addClass(
        """
        package com.macstab.glassbox.api;
        public @interface GlassBoxFor {
          Class<?> type() default void.class;
          String typeName() default "";
          String[] methods() default {};
          String[] fields() default {};
          String[] types() default {};
          boolean inherited() default false;
          Access[] allow() default {};
          String reason() default "";
          @interface List { GlassBoxFor[] value(); }
        }
        """);
    myFixture.addClass(
        "package com.macstab.glassbox.api; public enum Access { READ, WRITE, CALL, REFERENCE, NEW, EXTEND }");
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox private int state;
          @GlassBox(visibility = GlassBox.PACKAGE) private int nearby;
          @GlassBox(testClasses = "{class}Test") private int own;
          @GlassBox(allow = "read") private int readOnly;
          private int hidden;
          @GlassBox private void step() {}
        }
        """);
    myFixture.addClass(
        """
        package com.acme.sdk;
        public class Client {
          private int retries;
          private String url;
          private void reset() {}
          private static class Session { private Session() {} }
        }
        """);
    testRoot = myFixture.getTempDirFixture().findOrCreateDir("test");
    PsiTestUtil.addSourceRoot(getModule(), testRoot, true);
  }

  @Override
  protected void tearDown() throws Exception {
    try {
      PsiTestUtil.removeSourceRoot(getModule(), testRoot);
    } finally {
      super.tearDown();
    }
  }

  public void testGlassBoxElementsFollowTheirRules() {
    List<String> errors =
        accessErrors(
            "test/com/acme/other/CalcTest.java",
            """
            package com.acme.other;
            class CalcTest {
              void use(com.acme.Calc calc) {
                calc.state = 1;
                calc.step();
                int a = calc.own;
                int b = calc.readOnly;
                calc.readOnly = 2;
                int c = calc.nearby;
                int d = calc.hidden;
              }
            }
            """);

    assertEquals(List.of("readOnly", "nearby", "hidden"), errors);
  }

  public void testOtherRulesApplyToOtherTestClasses() {
    List<String> errors =
        accessErrors(
            "test/com/acme/other/PricingTest.java",
            """
            package com.acme.other;
            class PricingTest {
              int use(com.acme.Calc calc) { return calc.own + calc.state; }
            }
            """);

    assertEquals(List.of("own"), errors);
  }

  public void testGlassBoxForCoversTheDeclaringClassItsNestedClassesLambdasAndSubclasses() {
    myFixture.addFileToProject(
        "test/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(typeName = "com.acme.sdk.Client$Session")
        class ClientTest {
          @GlassBoxFor(methods = "reset", fields = "retries") Client client;
          void direct() {
            client.reset();
            client.retries++;
            Runnable r = () -> client.reset();
            Object s = new Client.Session();
            String u = client.url;
          }
          class Nested { void nested() { client.reset(); } }
        }
        """);
    List<String> declaring = errorsIn("test/com/acme/ClientTest.java");
    List<String> subclass =
        accessErrors(
            "test/com/acme/RetryClientTest.java",
            """
            package com.acme;
            class RetryClientTest extends ClientTest {
              void inherited() { client.reset(); int r = client.retries; }
            }
            """);
    List<String> other =
        accessErrors(
            "test/com/acme/OtherTest.java",
            """
            package com.acme;
            class OtherTest {
              void sneak(com.acme.sdk.Client client) { client.reset(); }
            }
            """);

    assertEquals("only the undeclared field stays an error", List.of("url"), declaring);
    assertEquals(List.of(), subclass);
    assertEquals(List.of("reset"), other);
  }

  public void testAccessKindsOfGlassBoxForAreRespected() {
    List<String> errors =
        accessErrors(
            "test/com/acme/ReadTest.java",
            """
            package com.acme;
            import com.acme.sdk.Client;
            import com.macstab.glassbox.api.Access;
            import com.macstab.glassbox.api.GlassBoxFor;
            class ReadTest {
              @GlassBoxFor(fields = "retries", allow = Access.READ) Client client;
              void use() {
                int r = client.retries;
                client.retries = 3;
              }
            }
            """);

    assertEquals(List.of("retries"), errors);
  }

  public void testMainCodeKeepsAllAccessErrors() {
    PsiFile file =
        myFixture.addFileToProject(
            "com/acme/Main.java",
            """
            package com.acme;
            class Main {
              int use(Calc calc) { return calc.state; }
            }
            """);
    myFixture.configureFromExistingVirtualFile(file.getVirtualFile());

    assertEquals(List.of("state"), names(myFixture.doHighlighting(HighlightSeverity.ERROR)));
  }

  public void testTestCodeExtendsSealedTypesOpenedWithUnsealAndMainCodeDoesNot() {
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        @GlassBox(unseal = true)
        public abstract sealed class Shape permits Circle {}
        """);
    myFixture.addClass("package com.acme; public final class Circle extends Shape {}");
    myFixture.addClass("package com.acme; public sealed interface Kept permits Only {}");
    myFixture.addClass("package com.acme; public final class Only implements Kept {}");
    myFixture.addFileToProject(
        "test/com/acme/t/ShapeTest.java",
        """
        package com.acme.t;
        class ShapeTest {
          static final class Square extends com.acme.Shape {}
          static class Open extends com.acme.Shape {}
          com.acme.Shape local() {
            class Local extends com.acme.Shape {}
            return new com.acme.Shape() {};
          }
          static final class Sneaky implements com.acme.Kept {}
        }
        """);
    myFixture.addFileToProject(
        "com/acme/Rogue.java", "package com.acme; final class Rogue extends Shape {}");

    myFixture.configureFromTempProjectFile("test/com/acme/t/ShapeTest.java");
    String text = myFixture.getEditor().getDocument().getText();
    List<String> testErrors =
        myFixture.doHighlighting(HighlightSeverity.ERROR).stream()
            .map(info -> text.substring(info.getStartOffset(), info.getEndOffset()))
            .toList();
    myFixture.configureFromTempProjectFile("com/acme/Rogue.java");
    List<HighlightInfo> mainErrors = myFixture.doHighlighting(HighlightSeverity.ERROR);

    // Only the type without unseal keeps its errors in the test; main code keeps every error.
    assertEquals(List.of("com.acme.Kept", "com.acme.Kept"), testErrors);
    assertFalse(mainErrors.isEmpty());
  }

  private List<String> accessErrors(String path, String source) {
    myFixture.addFileToProject(path, source);
    return errorsIn(path);
  }

  private List<String> errorsIn(String path) {
    myFixture.configureFromTempProjectFile(path);
    return names(myFixture.doHighlighting(HighlightSeverity.ERROR));
  }

  /** The highlighted text of every error, in source order. */
  private List<String> names(List<HighlightInfo> errors) {
    String text = myFixture.getEditor().getDocument().getText();
    return errors.stream()
        .filter(info -> info.getDescription() != null && info.getDescription().contains("access"))
        .sorted(java.util.Comparator.comparingInt(HighlightInfo::getStartOffset))
        .map(info -> text.substring(info.getStartOffset(), info.getEndOffset()))
        .toList();
  }

  public void testPolicyTestSourceRootsOverrideTheProjectsOwnTestRoots() {
    // src/testFixtures/java is not named by the policy: main, even though the project's own
    // source roots (set by the IDE's import of the Gradle java-test-fixtures plugin) mark it test.
    assertFalse(
        GlassBoxErrorFilter.isTestCode(
            List.of("/p/src/test/java"), "/p/src/testFixtures/java/a/Fixture.java", true));
    // Named by the policy: test, regardless of what the project's own source roots say.
    assertTrue(
        GlassBoxErrorFilter.isTestCode(
            List.of("/p/src/test/java"), "/p/src/test/java/a/ATest.java", false));
    // Without a policy: the project's own notion of test code decides.
    assertTrue(GlassBoxErrorFilter.isTestCode(List.of(), "/p/src/main/java/a/A.java", true));
  }
}
