/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.File;
import java.lang.reflect.Field;
import java.net.URL;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import org.netbeans.api.java.source.JavaSource;
import org.netbeans.junit.NbTestCase;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

import com.macstab.glassbox.jdt.fixes.DeclarationChecks;
import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.util.TreePath;

/** The declaration checks of the build as NetBeans hints, through the real hints engine. */
public class DeclarationHintTest extends NbTestCase {

  static final String GLASSBOX =
      """
      package com.macstab.glassbox;
      public @interface GlassBox {
        String OVERRIDE = "override";
        String value() default "";
        String until() default "";
        String[] accept() default {};
      }
      """;

  static final String GLASSBOX_AUDIT =
      """
      package com.macstab.glassbox;
      public @interface GlassBoxAudit {
        int LOW = 1;
        int risk() default 0;
        String ticket() default "";
      }
      """;

  static final String GLASSBOX_FOR =
      """
      package com.macstab.glassbox.api;
      public @interface GlassBoxFor {
        Class<?> type() default void.class;
        String typeName() default "";
        String[] methods() default {};
        String[] fields() default {};
        String reason() default "";
        Conflict[] accept() default {};
      }
      """;

  static final String CONFLICT =
      """
      package com.macstab.glassbox.api;
      public enum Conflict { OVERRIDE, FRAMEWORK }
      """;

  private static final String REQUIRE_REASON_AND_EXPIRY =
      PolicyJson.write(Policy.builder().requiredAttributes(List.of("value", "until")).build());

  private static final String REQUIRE_AUDIT =
      PolicyJson.write(Policy.builder().requiredAudit(List.of("risk", "ticket")).build());

  public DeclarationHintTest(String name) {
    super(name);
  }

  public void testGlassBoxInMainCodeIsCheckedWithTheRulesOfTheBuild() throws Exception {
    String color =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        enum Color { RED; @GlassBox("why") private Color() {} }
        """;

    HintTest.create()
        .input("src/main/java/com/acme/Color.java", color)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .run(DeclarationHint.class)
        .assertWarnings(
            Positions.span(color, "@GlassBox(\"why\")")
                + ":error:[GB0101] com.acme.Color(): enum constructors cannot be opened; the JVM forbids creating"
                + " enums");
  }

  public void testATestApiUseInMainCodeIsMarkedAtItsNameAndNoOtherProblemThere() throws Exception {
    String main =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        import com.macstab.glassbox.api.Conflict;
        enum Main {
          RED;
          Conflict conflict = Conflict.FRAMEWORK;
          @GlassBox("why") private Main() {}
        }
        """;
    String testApi =
        ":error:[GB0212] com.macstab.glassbox.api.Conflict: is GlassBox's test API; use it in test"
            + " code only, main code ships with the product";
    // The first use after the import: the field's type.
    String withoutImport = main.replace("api.Conflict;", "api.XXXXXXXX;");

    HintTest.create()
        .input("src/main/java/com/acme/Main.java", main)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("src/main/java/com/macstab/glassbox/api/Conflict.java", CONFLICT)
        .run(DeclarationHint.class)
        .assertContainsWarnings(
            Positions.span(main, "@GlassBox(\"why\")")
                + ":error:[GB0101] com.acme.Main(): enum constructors cannot be opened; the JVM"
                + " forbids creating enums",
            Positions.span(withoutImport, "Conflict") + testApi);
  }

  public void testOpenedMembersGetNoHintTheirGlyphMarksThem() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        class Calc { @GlassBox("reset per test") private int state; }
        """;

    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", calc)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .run(DeclarationHint.class)
        // OpenedAnnotations puts a glyph in the margin; the hint adds nothing for a valid one.
        .assertWarnings();
  }

  public void testGlassBoxForInTestCodeIsCheckedAgainstTheTarget() throws Exception {
    HintTest.create(); // bootstraps the filesystem FileUtil.toFileObject needs
    URL library =
        LibraryJar.compile(
            getWorkDir().toPath(),
            Map.of(
                "com/acme/sdk/Client.java",
                "package com.acme.sdk; public class Client { private void reset() {} }"));
    String test =
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        class ClientTest {
          @GlassBoxFor(reason = "why", methods = "reset") Client fine;
          @GlassBoxFor(reason = "why", methods = "missing") Client wrong;
        }
        """;

    HintTest.create()
        .classpath(library)
        .input("src/test/java/com/acme/ClientTest.java", test)
        .input("src/test/java/com/macstab/glassbox/api/GlassBoxFor.java", GLASSBOX_FOR)
        .input("src/test/java/com/macstab/glassbox/api/Conflict.java", CONFLICT)
        .run(DeclarationHint.class)
        .assertWarnings(
            Positions.span(test, "@GlassBoxFor(reason = \"why\", methods = \"missing\")")
                + ":error:[GB0203] com.acme.ClientTest.wrong: methods pattern \"missing\" matches nothing in Client");
  }

  public void testAttributesTheProjectPolicyRequiresAreCheckedWithAFix() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        class Calc { @GlassBox private int state; }
        """;
    String reason =
        ":error:[GB0112] com.acme.Calc.state: a reason is required: write @GlassBox(\"why the test needs this\")";

    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", calc)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("build/glassbox/policy.json", REQUIRE_REASON_AND_EXPIRY, false)
        .run(DeclarationHint.class)
        .assertWarnings(
            Positions.span(calc, "@GlassBox") + reason,
            Positions.span(calc, "@GlassBox")
                + ":error:[GB0113] com.acme.Calc.state: the project's GlassBox policy requires a version in until")
        .findWarning(Positions.span(calc, "@GlassBox") + reason)
        .assertFixes(AddMissingAttributes.LABEL);
  }

  public void testAMissingExpiryTheProjectPolicyRequiresGetsTheFixToo() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        class Calc { @GlassBox("why") private int state; }
        """;

    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", calc)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("build/glassbox/policy.json", REQUIRE_REASON_AND_EXPIRY, false)
        .run(DeclarationHint.class)
        .assertWarnings(
            Positions.span(calc, "@GlassBox(\"why\")")
                + ":error:[GB0113] com.acme.Calc.state: the project's GlassBox policy requires a version in until")
        .findWarning(
            Positions.span(calc, "@GlassBox(\"why\")")
                + ":error:[GB0113] com.acme.Calc.state: the project's GlassBox policy requires a version in until")
        .assertFixes(AddMissingAttributes.LABEL);
  }

  public void testAnAuditTheProjectPolicyRequiresIsCheckedWithAFixToAddIt() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        import com.macstab.glassbox.GlassBoxAudit;
        class Calc {
          @GlassBox("bare") private int bare;
          @GlassBoxAudit(ticket = "PAY-1") @GlassBox("unrated") private int unrated;
          @GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = "PAY-2") @GlassBox("complete") int c;
        }
        """;
    String bare =
        Positions.span(calc, "@GlassBox(\"bare\")")
            + ":error:[GB0108] com.acme.Calc.bare: the project's GlassBox policy requires audit data: risk, ticket;"
            + " add @GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = \"...\")";
    String unrated =
        Positions.span(calc, "@GlassBox(\"unrated\")")
            + ":error:[GB0108] com.acme.Calc.unrated: the project's GlassBox policy requires audit data: risk; add"
            + " @GlassBoxAudit(risk = GlassBoxAudit.LOW)";

    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", calc)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("src/main/java/com/macstab/glassbox/GlassBoxAudit.java", GLASSBOX_AUDIT)
        .input("build/glassbox/policy.json", REQUIRE_AUDIT, false)
        .run(DeclarationHint.class)
        .assertWarnings(bare, unrated)
        .findWarning(bare)
        .assertFixes(GlassBoxFixes.ADD_AUDIT);
  }

  public void testAnIncompleteAuditIsCompletedByHandNoSecondOneIsOffered() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        import com.macstab.glassbox.GlassBoxAudit;
        class Calc {
          @GlassBoxAudit(ticket = "PAY-1") @GlassBox("unrated") private int unrated;
        }
        """;
    String unrated =
        Positions.span(calc, "@GlassBox(\"unrated\")")
            + ":error:[GB0108] com.acme.Calc.unrated: the project's GlassBox policy requires audit data: risk; add"
            + " @GlassBoxAudit(risk = GlassBoxAudit.LOW)";

    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", calc)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("src/main/java/com/macstab/glassbox/GlassBoxAudit.java", GLASSBOX_AUDIT)
        .input("build/glassbox/policy.json", REQUIRE_AUDIT, false)
        .run(DeclarationHint.class)
        .findWarning(unrated)
        .assertFixes();
  }

  public void testAddsTheMissingAttributesAsPlaceholders() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        class Calc {
          @GlassBox int a;
          @GlassBox() int b;
          @GlassBox("pricing rules") int c;
          @GlassBox(accept = GlassBox.OVERRIDE) int d() { return 2; }
          @GlassBox(value = "", until = "") int e;
        }
        """;
    // HintTest keys its directory by the calling test method: create it here, not in a helper.
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", calc, false)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .run(DeclarationHint.class);
    FileObject file = sourceFile("src/main/java/com/acme/Calc.java");
    Policy expiry = Policy.builder().requiredAttributes(List.of("until")).build();
    Policy strict = Policy.builder().requiredAttributes(List.of("value", "until")).build();

    assertEquals(
        "@GlassBox(value = \"\", until = \"\") int a;",
        line(compute(file, "@GlassBox int a", strict), "int a"));
    assertEquals(
        "@GlassBox(value = \"\", until = \"\") int b;",
        line(compute(file, "@GlassBox() int b", strict), "int b"));
    assertEquals(
        "@GlassBox(value = \"pricing rules\", until = \"\") int c;",
        line(compute(file, "@GlassBox(\"pricing", expiry), "int c"));
    assertEquals(
        "@GlassBox(accept = GlassBox.OVERRIDE, value = \"\") int d() { return 2; }",
        line(compute(file, "@GlassBox(accept", Policy.defaults()), "int d"));
    assertNull("nothing is missing", compute(file, "@GlassBox(value", strict));
    // The reason is always required now, whatever the policy.
    assertEquals(
        "@GlassBox(\"\") int a;",
        line(compute(file, "@GlassBox int a", Policy.defaults()), "int a"));
    assertNull("nothing is required", compute(file, "@GlassBox(\"pricing", Policy.defaults()));
  }

  public void testAReasonThatIsAConcatenationKeepsItsWholeText() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        class Calc {
          @GlassBox("long reason " + "continued") int a;
        }
        """;
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", calc, false)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .run(DeclarationHint.class);
    FileObject file = sourceFile("src/main/java/com/acme/Calc.java");
    Policy expiry = Policy.builder().requiredAttributes(List.of("until")).build();

    assertEquals(
        "@GlassBox(value = \"long reason \" + \"continued\", until = \"\") int a;",
        line(compute(file, "@GlassBox(\"long", expiry), "int a"));
  }

  public void testTheCaretLandsInTheFirstPlaceholder() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        class Calc { @GlassBox("pricing rules") private int state; }
        """;
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", calc, false)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .run(DeclarationHint.class);

    AddMissingAttributes.Edit edit =
        compute(
            sourceFile("src/main/java/com/acme/Calc.java"),
            "@GlassBox",
            Policy.builder().requiredAttributes(List.of("until")).build());

    assertTrue(edit.text().substring(0, edit.caret()).endsWith("until = \""));
    assertTrue(edit.text().substring(edit.caret()).startsWith("\") private int state;"));
  }

  public void testAddsTheReasonOfAGlassBoxForThatAcceptsAConflict() throws Exception {
    String test =
        """
        package com.acme;
        import com.macstab.glassbox.api.Conflict;
        import com.macstab.glassbox.api.GlassBoxFor;
        class ClientTest {
          @GlassBoxFor(methods = "reset", accept = Conflict.FRAMEWORK) Client client;
        }
        class Client { private void reset() {} }
        """;
    HintTest.create()
        .input("src/test/java/com/acme/ClientTest.java", test, false)
        .input("src/test/java/com/macstab/glassbox/api/GlassBoxFor.java", GLASSBOX_FOR)
        .input("src/test/java/com/macstab/glassbox/api/Conflict.java", CONFLICT)
        .run(DeclarationHint.class);

    AddMissingAttributes.Edit edit =
        compute(
            sourceFile("src/test/java/com/acme/ClientTest.java"),
            "@GlassBoxFor",
            Policy.builder().requiredAttributes(List.of("until")).build());

    // until does not exist on @GlassBoxFor yet; only the reason is added.
    assertEquals(
        "@GlassBoxFor(methods = \"reset\", accept = Conflict.FRAMEWORK, reason = \"\") Client"
            + " client;",
        line(edit, "Client client"));
  }

  public void testNothingIsAddedAtAPlaceThatIsNoAnnotation() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        class Calc { @GlassBox int a; }
        """;
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", calc, false)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .run(DeclarationHint.class);
    FileObject file = sourceFile("src/main/java/com/acme/Calc.java");
    int offset = calc.indexOf("int a") + 1;
    Policy strict = Policy.builder().requiredAttributes(List.of("value", "until")).build();
    AddMissingAttributes.Edit[] result = {new AddMissingAttributes.Edit("unset", 0)};

    JavaSource.forFileObject(file)
        .runUserActionTask(
            controller -> {
              controller.toPhase(JavaSource.Phase.RESOLVED);
              TreePath path = controller.getTreeUtilities().pathFor(offset);
              assertFalse(path.getLeaf() instanceof AnnotationTree);
              result[0] = AddMissingAttributes.compute(controller, path, strict);
            },
            true);

    assertNull(result[0]);
  }

  /** The stripped line of the fixed text that contains {@code marker}. */
  private static String line(AddMissingAttributes.Edit edit, String marker) {
    assertNotNull("no fix", edit);
    for (String line : edit.text().split("\n")) {
      if (line.contains(marker)) {
        return line.strip();
      }
    }
    throw new AssertionError("marker not found: " + marker);
  }

  /** Runs {@link AddMissingAttributes#compute} on the annotation at a marker of a file. */
  private static AddMissingAttributes.Edit compute(FileObject file, String marker, Policy policy)
      throws Exception {
    String source = file.asText("UTF-8");
    int offset = source.indexOf(marker) + 1;
    assertTrue("marker not found: " + marker, offset > 0);
    AddMissingAttributes.Edit[] result = new AddMissingAttributes.Edit[1];
    JavaSource.forFileObject(file)
        .runUserActionTask(
            controller -> {
              controller.toPhase(JavaSource.Phase.RESOLVED);
              TreePath path = controller.getTreeUtilities().pathFor(offset);
              while (path != null && !(path.getLeaf() instanceof AnnotationTree)) {
                path = path.getParentPath();
              }
              result[0] = AddMissingAttributes.compute(controller, path, policy);
            },
            true);
    return result[0];
  }

  /** The {@link FileObject} of a file {@code HintTest.input} wrote, under its source root. */
  private FileObject sourceFile(String fileName) throws Exception {
    File file = new File(new File(getWorkDir(), "src"), fileName);
    FileUtil.refreshFor(file.getParentFile());
    FileObject fileObject = FileUtil.toFileObject(FileUtil.normalizeFile(file));
    assertNotNull("no FileObject for " + file, fileObject);
    return fileObject;
  }

  public void testABuildThatWritesANewPolicyChangesTheProblemsOfAnUnchangedText() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        class Calc { @GlassBox("why") private int state; }
        """;
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", calc)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .run(DeclarationHint.class)
        .assertWarnings();
    FileObject file = sourceFile("src/main/java/com/acme/Calc.java");
    assertFalse(
        "no GB0113 without a policy", hasExpiryProblem(DeclarationHint.checked(file, calc)));

    Files.writeString(
        Files.createDirectories(new File(getWorkDir(), "src/build/glassbox").toPath())
            .resolve("policy.json"),
        PolicyJson.write(Policy.builder().requiredAttributes(List.of("until")).build()));
    Thread.sleep(2_500); // past the window in which PolicyFiles reuses the policy it found

    assertTrue(
        "GB0113 once the build requires until",
        hasExpiryProblem(DeclarationHint.checked(file, calc)));
  }

  @SuppressWarnings("unchecked")
  private static boolean hasExpiryProblem(Object checked) throws Exception {
    Field field = checked.getClass().getDeclaredField("problems");
    field.setAccessible(true);
    return ((List<DeclarationChecks.Problem>) field.get(checked))
        .stream().anyMatch(problem -> problem.message().startsWith("[GB0113]"));
  }

  public void testTheCacheIsBoundedLikeTheOthersInsteadOfHoldingEveryTextForever()
      throws Exception {
    HintTest.create(); // bootstraps the filesystem FileUtil.toFileObject needs
    Field field = DeclarationHint.class.getDeclaredField("CHECKED");
    field.setAccessible(true);
    FileCache<?> cache = (FileCache<?>) field.get(null);

    int before = cache.size();
    FileObject first = colorFile("Color.java", "package com.acme; class Color {}");
    DeclarationHint.checked(first, "package com.acme; class Color {}");
    assertEquals("a new file gets a new entry", before + 1, cache.size());
    DeclarationHint.checked(first, "package com.acme; class Color { int x; }");
    assertEquals("the same file with new text replaces its entry", before + 1, cache.size());

    for (int i = 0; i < 40; i++) {
      FileObject other =
          colorFile("Other" + i + ".java", "package com.acme; class Other" + i + " {}");
      DeclarationHint.checked(other, "package com.acme; class Other" + i + " {}");
    }
    assertTrue("the cache keeps a bounded number of files", cache.size() <= 16);
  }

  private FileObject colorFile(String name, String text) throws Exception {
    java.nio.file.Path file = getWorkDir().toPath().resolve(name);
    Files.writeString(file, text);
    FileUtil.refreshFor(file.getParent().toFile());
    return FileUtil.toFileObject(FileUtil.normalizeFile(file.toFile()));
  }
}
