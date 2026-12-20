/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.File;
import java.net.URL;
import java.util.Locale;
import java.util.Map;

import org.netbeans.api.java.source.JavaSource;
import org.netbeans.junit.NbTestCase;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

import com.sun.source.tree.MemberSelectTree;
import com.sun.source.util.TreePath;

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

  public void testOffersNothingInAProjectWithoutGlassBox() throws Exception {
    HintTest.create()
        .input(
            "src/test/java/com/acme/other/CalcTest.java",
            """
            package com.acme.other;
            class CalcTest {
              int use(com.acme.Calc calc) { return calc.state; }
            }
            """,
            false)
        .input("src/main/java/com/acme/Calc.java", CALC)
        .run(OpenForTests.class)
        .assertWarnings();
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

  public void testDeclaresConstructorsWhateverTheLanguageOfTheCompilerMessages() throws Exception {
    HintTest.create(); // bootstraps the NetBeans filesystem (masterfs) FileUtil.toFileObject needs
    URL library =
        LibraryJar.compile(getWorkDir().toPath(), Map.of("com/acme/sdk/Client.java", CLIENT));
    String test = extendsFixture();
    Locale previous = Locale.getDefault();
    Locale.setDefault(Locale.GERMANY);
    try {
      withAnnotations(
              HintTest.create()
                  .classpath(library)
                  .input("src/test/java/com/acme/ClientTest.java", test, false))
          .run(OpenForTests.class)
          .findWarning(
              Positions.span(test, "new Client(\"x\")")
                  + ":verifier:Open 'Client.Client()' for this test class with @GlassBoxFor");
    } finally {
      Locale.setDefault(previous);
    }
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

  public void testComputesTheTextsTheChosenFixWrites() throws Exception {
    String test =
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """;
    // run() installs the classpaths javac needs to see the access error, as in the IDE.
    withAnnotations(
            HintTest.create()
                .input("src/test/java/com/acme/other/CalcTest.java", test, false)
                .input("src/main/java/com/acme/Calc.java", CALC))
        .run(OpenForTests.class);
    FileObject file = sourceFile("src/test/java/com/acme/other/CalcTest.java");
    FileObject calc = sourceFile("src/main/java/com/acme/Calc.java");

    HintResult forTests = compute(file, "calc.state", 0);
    HintResult onlyFor = compute(file, "calc.state", 1);

    assertEquals("Open 'Calc.state' for tests with @GlassBox", forTests.label());
    assertTrue(forTests.newTexts().get(calc), forTests.newTexts().get(calc).contains("@GlassBox"));
    assertEquals("Open 'Calc.state' only for CalcTest with @GlassBox", onlyFor.label());
    assertNull("there are two fixes only", compute(file, "calc.state", 2));
  }

  public void testANewLibraryDeclarationNamesItsEmptyReasonForTheCaret() throws Exception {
    HintTest hint = HintTest.create(); // also bootstraps the filesystem FileUtil.toFileObject needs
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
            hint.classpath(library).input("src/test/java/com/acme/ClientTest.java", test, false))
        .run(OpenForTests.class);
    FileObject file = sourceFile("src/test/java/com/acme/ClientTest.java");

    HintResult result = compute(file, "client.reset", 0);

    String written = result.newTexts().get(file);
    assertTrue(written, written.contains("@GlassBoxFor(methods = \"reset\", reason = \"\")"));
    // Between the quotes of reason = "".
    assertEquals(written.indexOf("reason = \"") + "reason = \"".length(), result.caret());
  }

  public void testComputesNothingInMainCode() throws Exception {
    String main =
        """
        package com.acme.other;
        class Use {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """;
    withAnnotations(
            HintTest.create()
                .input("src/main/java/com/acme/other/Use.java", main, false)
                .input("src/main/java/com/acme/Calc.java", CALC))
        .run(OpenForTests.class);

    assertNull(compute(sourceFile("src/main/java/com/acme/other/Use.java"), "calc.state", 0));
  }

  public void testAMemberWithoutAnAccessErrorSkipsTheProjectCheck() throws Exception {
    String test =
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.shown; }
        }
        """;
    withAnnotations(
        HintTest.create()
            .input("src/test/java/com/acme/other/CalcTest.java", test, false)
            .input(
                "src/main/java/com/acme/Calc.java",
                "package com.acme;\npublic class Calc { public int shown; }\n"));
    int before = GlassBoxProject.inTestsChecks.get();

    HintResult result =
        compute(sourceFile("src/test/java/com/acme/other/CalcTest.java"), "calc.shown", 0);

    assertNull(result);
    assertEquals(
        "the classpath and policy lookups come after the access error check",
        before,
        GlassBoxProject.inTestsChecks.get());
  }

  public void testAMethodCallWithTheWrongArgumentsIsNoAccessError() throws Exception {
    String calc =
        """
        package com.acme;
        public class Calc {
          public int twice(int value) { return 2 * value; }
        }
        """;
    String test =
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.twice("x"); }
        }
        """;

    withAnnotations(
            HintTest.create()
                .input("src/test/java/com/acme/other/CalcTest.java", test, false)
                .input("src/main/java/com/acme/Calc.java", calc))
        .run(OpenForTests.class)
        .assertWarnings();
  }

  public void testANewThatFitsAnAccessibleConstructorsArityIsNoAccessError() throws Exception {
    String calc =
        """
        package com.acme;
        public class Calc {
          private Calc(int state) {}
          public Calc(String name) {}
        }
        """;
    String test =
        """
        package com.acme.other;
        class CalcTest {
          Object create() { return new com.acme.Calc(true); }
        }
        """;

    withAnnotations(
            HintTest.create()
                .input("src/test/java/com/acme/other/CalcTest.java", test, false)
                .input("src/main/java/com/acme/Calc.java", calc))
        .run(OpenForTests.class)
        .assertWarnings();
  }

  public void testATreeWithoutAPlaceInTheSourceGetsNoFix() throws Exception {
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
        .run(OpenForTests.class);
    FileObject file = sourceFile("src/test/java/com/acme/other/CalcTest.java");
    Object[] results = new Object[4];

    JavaSource.forFileObject(file)
        .runModificationTask(copy -> {
          copy.toPhase(JavaSource.Phase.RESOLVED);
          // The super() of the constructor javac adds: a start, but no end in the source.
          TreePath generated = generatedSuper(copy);
          // A tree a fix is about to add: neither start nor end.
          TreePath added =
              new TreePath(
                  new TreePath(copy.getCompilationUnit()), copy.getTreeMaker().Identifier("state"));
          results[0] = OpenForTests.compute(copy, generated, 0);
          results[1] = OpenForTests.compute(copy, added, 0);
          results[2] = OpenForTests.label(copy, generated);
          results[3] = OpenForTests.label(copy, added);
        });

    assertEquals(java.util.Arrays.asList(null, null, null, null), java.util.Arrays.asList(results));
  }

  /** The {@code super} of the default constructor javac generates for the test class. */
  private static TreePath generatedSuper(org.netbeans.api.java.source.CompilationInfo info) {
    TreePath[] found = new TreePath[1];
    new com.sun.source.util.TreePathScanner<Void, Void>() {
      @Override
      public Void visitIdentifier(com.sun.source.tree.IdentifierTree tree, Void unused) {
        if (tree.getName().contentEquals("super") && found[0] == null) {
          found[0] = getCurrentPath();
        }
        return super.visitIdentifier(tree, unused);
      }
    }.scan(info.getCompilationUnit(), null);
    assertNotNull("javac generates the default constructor", found[0]);
    return found[0];
  }

  /** The {@link FileObject} of a file {@code HintTest.input} wrote, under its source root. */
  private FileObject sourceFile(String fileName) throws Exception {
    File file = new File(new File(getWorkDir(), "src"), fileName);
    FileUtil.refreshFor(file.getParentFile());
    FileObject fileObject = FileUtil.toFileObject(FileUtil.normalizeFile(file));
    assertNotNull("no FileObject for " + file, fileObject);
    return fileObject;
  }

  /** Runs {@link OpenForTests#compute} on the member select at a marker, as the lazy fix does. */
  private static HintResult compute(FileObject file, String marker, int index) throws Exception {
    String source = file.asText("UTF-8");
    int offset = source.indexOf(marker);
    assertTrue("marker not found: " + marker, offset >= 0);
    HintResult[] result = new HintResult[1];
    JavaSource.forFileObject(file)
        .runUserActionTask(
            controller -> {
              controller.toPhase(JavaSource.Phase.RESOLVED);
              TreePath path = controller.getTreeUtilities().pathFor(offset + marker.length() - 1);
              while (path != null && !(path.getLeaf() instanceof MemberSelectTree)) {
                path = path.getParentPath();
              }
              result[0] = OpenForTests.compute(controller, path, index);
            },
            true);
    return result[0];
  }
}
