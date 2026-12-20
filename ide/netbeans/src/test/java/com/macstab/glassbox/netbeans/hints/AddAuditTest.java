/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;

import org.netbeans.api.java.source.CompilationController;
import org.netbeans.api.java.source.JavaSource;
import org.netbeans.junit.NbTestCase;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

import com.sun.source.tree.MethodTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;

/** The optional {@code @GlassBoxAudit} on an element that {@code @GlassBox} opens. */
public class AddAuditTest extends NbTestCase {

  private static final String GLASSBOX =
      """
      package com.macstab.glassbox;
      public @interface GlassBox { String value() default ""; }
      """;

  private static final String GLASSBOX_AUDIT =
      """
      package com.macstab.glassbox;
      public @interface GlassBoxAudit { int risk() default 0; String ticket() default ""; }
      """;

  private static final String CALC =
      """
      package com.acme;
      import com.macstab.glassbox.GlassBox;
      import com.macstab.glassbox.GlassBoxAudit;
      class Calc {
        @GlassBox("why") private int state;
        @GlassBoxAudit(risk = 2) @GlassBox("why") private int audited;
        private int plain;
        @GlassBox("why") private void step() { int inBody = 1; }
      }
      """;

  public AddAuditTest(String name) {
    super(name);
  }

  public void testTheAuditIsInsertedWithTheCaretInTheTicket() throws Exception {
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", CALC, false)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("src/main/java/com/macstab/glassbox/GlassBoxAudit.java", GLASSBOX_AUDIT)
        .run(AddAudit.class);

    AddMissingAttributes.Edit edit = compute("state");

    assertNotNull(edit);
    assertTrue(
        edit.text(),
        edit.text()
            .contains(
                "@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = \"\")"
                    + " @GlassBox(\"why\") private int state;"));
    assertTrue(edit.text().substring(0, edit.caret()).endsWith("ticket = \""));
    assertTrue(
        edit.text()
            .substring(edit.caret())
            .startsWith("\") @GlassBox(\"why\") private int state;"));
    // A method too, from its declaration.
    assertNotNull(compute("step"));
  }

  public void testNothingIsOfferedWhereTheAuditDoesNotApply() throws Exception {
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", CALC, false)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("src/main/java/com/macstab/glassbox/GlassBoxAudit.java", GLASSBOX_AUDIT)
        .run(AddAudit.class);

    assertNull("an audit exists already", compute("audited"));
    assertNull("not opened", compute("plain"));
  }

  public void testItIsAHintOnTheOpenedElementsOnly() throws Exception {
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", CALC)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("src/main/java/com/macstab/glassbox/GlassBoxAudit.java", GLASSBOX_AUDIT)
        .run(AddAudit.class)
        .assertWarnings(
            Positions.span(CALC, "state") + ":hint:Add @GlassBoxAudit",
            Positions.span(CALC, "step") + ":hint:Add @GlassBoxAudit");
  }

  public void testNothingIsOfferedInTestCode() throws Exception {
    String test =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        class CalcTest {
          @GlassBox("why") private int state;
        }
        """;

    HintTest.create()
        .input("src/test/java/com/acme/CalcTest.java", test)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("src/main/java/com/macstab/glassbox/GlassBoxAudit.java", GLASSBOX_AUDIT)
        .run(AddAudit.class)
        .assertWarnings();
  }

  public void testTheLazyFixComputesTheEditWhenItIsApplied() throws Exception {
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", CALC, false)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("src/main/java/com/macstab/glassbox/GlassBoxAudit.java", GLASSBOX_AUDIT)
        .run(AddAudit.class);

    Map<FileObject, String> changes = changes("state");

    assertEquals(1, changes.size());
    String text = changes.values().iterator().next();
    assertTrue(
        text,
        text.contains(
            "@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = \"\")"
                + " @GlassBox(\"why\") private int state;"));
    assertTrue("an audit exists already", changes("audited").isEmpty());
  }

  public void testAnOpenedLocalVariableGetsNoAudit() throws Exception {
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", LOCAL, false)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("src/main/java/com/macstab/glassbox/GlassBoxAudit.java", GLASSBOX_AUDIT)
        .run(AddAudit.class);

    assertNull("only members and types carry an audit", compute("local"));
  }

  private static final String LOCAL =
      """
      package com.acme;
      import com.macstab.glassbox.GlassBox;
      class Calc {
        void step() { @GlassBox("why") int local = 1; }
      }
      """;

  public void testAPlaceWithoutADeclarationGetsNoAudit() throws Exception {
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", CALC, false)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("src/main/java/com/macstab/glassbox/GlassBoxAudit.java", GLASSBOX_AUDIT)
        .run(AddAudit.class);
    boolean[] applies = {true};

    onElement(
        "inBody",
        (controller, path) ->
            // The initializer of the local variable: an expression, no element of its own.
            applies[0] =
                AddAudit.applies(
                    controller,
                    new TreePath(path, ((VariableTree) path.getLeaf()).getInitializer())));

    assertFalse(applies[0]);
  }

  /** What the lazy fix would write for the field or method named {@code name}. */
  private Map<FileObject, String> changes(String name) throws Exception {
    Map<FileObject, String> result = new HashMap<>();
    onElement(name, (controller, path) -> result.putAll(LazyAuditFix.changes(controller, path)));
    return result;
  }

  /** The edit for the field or method named {@code name}, from its tree. */
  private AddMissingAttributes.Edit compute(String name) throws Exception {
    AddMissingAttributes.Edit[] result = new AddMissingAttributes.Edit[1];
    onElement(name, (controller, path) -> result[0] = AddAudit.compute(controller, path));
    return result[0];
  }

  public void testApplyingTheLazyFixWritesTheAuditIntoTheFile() throws Exception {
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", CALC, false)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("src/main/java/com/macstab/glassbox/GlassBoxAudit.java", GLASSBOX_AUDIT)
        .run(AddAudit.class);
    FileObject file = calcFile();

    JavaSource.forFileObject(file)
        .runModificationTask(copy -> {
          copy.toPhase(JavaSource.Phase.RESOLVED);
          LazyAuditFix.apply(copy, find(copy, "state"));
        })
        .commit();

    String text = file.asText();
    assertTrue(
        text,
        text.contains(
            "@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = \"\")"
                + " @GlassBox(\"why\") private int state;"));
  }

  private FileObject calcFile() throws Exception {
    File file = new File(new File(getWorkDir(), "src"), "src/main/java/com/acme/Calc.java");
    FileUtil.refreshFor(file.getParentFile());
    FileObject fileObject = FileUtil.toFileObject(FileUtil.normalizeFile(file));
    assertNotNull("no FileObject for " + file, fileObject);
    return fileObject;
  }

  private void onElement(String name, BiConsumer<CompilationController, TreePath> action)
      throws Exception {
    JavaSource.forFileObject(calcFile())
        .runUserActionTask(
            controller -> {
              controller.toPhase(JavaSource.Phase.RESOLVED);
              action.accept(controller, find(controller, name));
            },
            true);
  }

  /** The tree path of the field or method named {@code name}. */
  private static TreePath find(CompilationController controller, String name) {
    TreePath[] result = new TreePath[1];
    new com.sun.source.util.TreePathScanner<Void, Void>() {
      @Override
      public Void visitVariable(VariableTree tree, Void unused) {
        pick(tree.getName().toString(), getCurrentPath());
        return super.visitVariable(tree, unused);
      }

      @Override
      public Void visitMethod(MethodTree tree, Void unused) {
        pick(tree.getName().toString(), getCurrentPath());
        return super.visitMethod(tree, unused);
      }

      private void pick(String found, TreePath path) {
        if (found.equals(name)) {
          result[0] = path;
        }
      }
    }.scan(controller.getCompilationUnit(), null);
    return result[0];
  }
}
