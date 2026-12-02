/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.net.URL;
import java.util.Map;

import org.netbeans.junit.NbTestCase;
import org.netbeans.modules.java.hints.test.api.HintTest;

/**
 * Ports the behavioural spec of {@code GlassBoxFixesTest} (Eclipse) to javac hints: that the hint
 * fires with the right message where (and only where) javac reports the access as an error, and
 * offers the right fix label. {@code HintTest}'s own {@code applyFix} unconditionally touches the
 * Java editor's preferences through {@code MimeLookup}, which fails ({@code PreferencesImpl}:
 * "Can't fire preferenceChange event for null key or value") outside a running IDE, no matter which
 * {@code Preferences} a {@code @MimeRegistration} of our own offers instead (confirmed with one at
 * {@code position = 0}, still not consulted) — so applying the fix and asserting the resulting
 * source is done directly against {@code StandaloneProject}/{@code glassbox-jdt-fixes} in {@code
 * StandaloneProjectTest}, which exercises the exact same code the fixes here run.
 */
public class OpenForTestsTest extends NbTestCase {

  private static final String ANNOTATIONS =
      """
      package com.macstab.glassbox;
      public @interface GlassBox { String value() default ""; }
      """;

  private static final String API =
      """
      package com.macstab.glassbox.api;
      public @interface GlassBoxFor {
        Class<?> type() default void.class;
        String typeName() default "";
        String[] methods() default {};
        String[] fields() default {};
        String[] constructors() default {};
        String[] types() default {};
        String reason() default "";
      }
      """;

  private static final String CALC =
      """
      package com.acme;
      public class Calc {
        private int state;
        private Calc(int state) { this.state = state; }
        public Calc() {}
        private int twice(int value) { return 2 * value; }
      }
      """;

  private static final String CLIENT =
      """
      package com.acme.sdk;
      public class Client {
        private int retries;
        private Client(String url) { this.url = url; }
        public Client() {}
        private void reset() {}
        private String url;
      }
      """;

  public OpenForTestsTest(String name) {
    super(name);
  }

  /** Adds the {@code @GlassBox}/{@code @GlassBoxFor} declarations; never the first input. */
  private static HintTest withAnnotations(HintTest hintTest) throws Exception {
    return hintTest
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", ANNOTATIONS)
        .input("src/main/java/com/macstab/glassbox/api/GlassBoxFor.java", API);
  }

  public void testOpensAMemberOfTheMainCodeWithGlassBox() throws Exception {
    String test =
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """;

    withAnnotations(
            HintTest.create()
                .input("src/test/java/com/acme/other/CalcTest.java", test, false)
                .input("src/main/java/com/acme/Calc.java", CALC))
        .run(OpenForTests.class)
        .findWarning(
            Positions.span(test, "calc.state")
                + ":verifier:Open 'Calc.state' for tests with @GlassBox")
        .assertFixes(
            "Open 'Calc.state' for tests with @GlassBox",
            "Open 'Calc.state' only for CalcTest with @GlassBox");
  }

  public void testOpensALibraryMemberOnTheFieldItIsReachedThrough() throws Exception {
    HintTest.create(); // bootstraps the NetBeans filesystem (masterfs) FileUtil.toFileObject needs
    URL library =
        LibraryJar.compile(getWorkDir().toPath(), Map.of("com/acme/sdk/Client.java", CLIENT));
    String test =
        """
        package com.acme;
        import com.acme.sdk.Client;
        class ClientTest {
          Client client = new Client();
          void use() { client.reset(); }
        }
        """;

    withAnnotations(
            HintTest.create()
                .classpath(library)
                .input("src/test/java/com/acme/ClientTest.java", test, false))
        .run(OpenForTests.class)
        .findWarning(
            Positions.span(test, "client.reset")
                + ":verifier:Open 'Client.reset()' for this test class with @GlassBoxFor")
        .assertFixes("Open 'Client.reset()' for this test class with @GlassBoxFor");
  }

  private static String extendsFixture() {
    return """
    package com.acme;
    import com.acme.sdk.Client;
    import com.macstab.glassbox.api.GlassBoxFor;
    class ClientTest {
      @GlassBoxFor(methods = "reset", reason = "retries") Client client = new Client();
      void use() { client.reset(); int r = client.retries; }
      Object create() { return new Client("x"); }
    }
    """;
  }

  public void testExtendsAnExistingDeclarationWithAnotherField() throws Exception {
    HintTest.create(); // bootstraps the NetBeans filesystem (masterfs) FileUtil.toFileObject needs
    URL library =
        LibraryJar.compile(getWorkDir().toPath(), Map.of("com/acme/sdk/Client.java", CLIENT));
    String test = extendsFixture();

    withAnnotations(
            HintTest.create()
                .classpath(library)
                .input("src/test/java/com/acme/ClientTest.java", test, false))
        .run(OpenForTests.class)
        .findWarning(
            Positions.span(test, "client.retries")
                + ":verifier:Open 'Client.retries' for this test class with @GlassBoxFor")
        .assertFixes("Open 'Client.retries' for this test class with @GlassBoxFor");
  }

  public void testDeclaresConstructorsOnTheClass() throws Exception {
    HintTest.create(); // bootstraps the NetBeans filesystem (masterfs) FileUtil.toFileObject needs
    URL library =
        LibraryJar.compile(getWorkDir().toPath(), Map.of("com/acme/sdk/Client.java", CLIENT));
    String test = extendsFixture();

    withAnnotations(
            HintTest.create()
                .classpath(library)
                .input("src/test/java/com/acme/ClientTest.java", test, false))
        .run(OpenForTests.class)
        .findWarning(
            Positions.span(test, "new Client(\"x\")")
                + ":verifier:Open 'Client.Client()' for this test class with @GlassBoxFor")
        .assertFixes("Open 'Client.Client()' for this test class with @GlassBoxFor");
  }

  public void testOffersNothingForMainCode() throws Exception {
    withAnnotations(
            HintTest.create()
                .input(
                    "src/main/java/com/acme/Main.java",
                    "package com.acme; class Main { int use(Calc calc) { return calc.state; } }",
                    false)
                .input("src/main/java/com/acme/Calc.java", CALC))
        .run(OpenForTests.class)
        .assertWarnings();
  }

  public void testOffersNothingWhenTheMemberAlreadyCarriesGlassBox() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox private int state;
        }
        """;
    String test =
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """;

    withAnnotations(
            HintTest.create()
                .input("src/test/java/com/acme/other/CalcTest.java", test, false)
                .input("src/main/java/com/acme/Calc.java", calc))
        .run(OpenForTests.class)
        .assertWarnings();
  }

  public void testOffersNothingForJdkClasses() throws Exception {
    HintTest.create()
        .input(
            "src/test/java/com/acme/JdkTest.java",
            "package com.acme; class JdkTest { int use(String s) { return s.hashCode(); } }")
        .run(OpenForTests.class)
        .assertWarnings();
  }
}
