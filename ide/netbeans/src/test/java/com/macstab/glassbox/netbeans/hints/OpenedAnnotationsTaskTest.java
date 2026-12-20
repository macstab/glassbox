/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.awt.EventQueue;
import java.io.File;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.text.StyledDocument;

import org.netbeans.api.java.source.CancellableTask;
import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.api.java.source.JavaSource;
import org.netbeans.junit.NbTestCase;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.openide.cookies.EditorCookie;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.text.Annotation;

import com.macstab.glassbox.jdt.fixes.DeclarationChecks;

/** The editor task that marks the opened members of a main file and counts their uses in tests. */
public class OpenedAnnotationsTaskTest extends NbTestCase {

  private static final String CALC =
      """
      package com.acme;
      import com.macstab.glassbox.GlassBox;
      public class Calc {
        @GlassBox private int state;
      }
      """;

  private static final String GLASSBOX =
      "package com.macstab.glassbox;\npublic @interface GlassBox { String value() default \"\"; }\n";

  private static final String COUNTED = "Opened for tests by @GlassBox · 0 uses in tests";

  public OpenedAnnotationsTaskTest(String name) {
    super(name);
  }

  public void testTheGlyphOfAnOpenedMemberGetsItsUsesInTests() throws Exception {
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", CALC)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX);
    FileObject calc = file("src/src/main/java/com/acme/Calc.java");
    StyledDocument document =
        DataObject.find(calc).getLookup().lookup(EditorCookie.class).openDocument();
    CancellableTask<CompilationInfo> task = new OpenedAnnotations().createTask(calc);
    // NetBeans cancels the run a new one supersedes: that must not cancel the new one.
    task.cancel();

    JavaSource.forFileObject(calc)
        .runUserActionTask(
            info -> {
              info.toPhase(JavaSource.Phase.RESOLVED);
              task.run(info);
            },
            true);

    assertEquals(List.of(COUNTED), awaitGlyphs(document, COUNTED));
  }

  public void testTheCountReplacesTheGlyphs() throws Exception {
    HintTest.create().input("src/main/java/com/acme/Calc.java", CALC);
    OpenedAnnotationsTest.EditorDocument document = documentWith(CALC);

    OpenedAnnotations.count(
        document, file("src/src/main/java/com/acme/Calc.java"), CALC, marks(), () -> false);

    assertEquals(List.of(COUNTED), awaitGlyphs(document, COUNTED));
  }

  public void testACountThatWasCancelledWhileCountingShowsNothing() throws Exception {
    HintTest.create().input("src/main/java/com/acme/Calc.java", CALC);
    OpenedAnnotationsTest.EditorDocument document = documentWith(CALC);

    OpenedAnnotations.count(
        document, file("src/src/main/java/com/acme/Calc.java"), CALC, marks(), () -> true);

    EventQueue.invokeAndWait(() -> {});
    assertTrue(OpenedAnnotations.attached(document).isEmpty());
  }

  public void testACountThatWasCancelledAfterItFinishedShowsNothing() throws Exception {
    HintTest.create().input("src/main/java/com/acme/Calc.java", CALC);
    OpenedAnnotationsTest.EditorDocument document = documentWith(CALC);
    AtomicInteger asked = new AtomicInteger();

    // The count asks once, at its end (there are no test roots to search); the run is cancelled
    // right after.
    OpenedAnnotations.count(
        document,
        file("src/src/main/java/com/acme/Calc.java"),
        CALC,
        marks(),
        () -> asked.incrementAndGet() > 1);

    EventQueue.invokeAndWait(() -> {});
    assertEquals(2, asked.get());
    assertTrue(OpenedAnnotations.attached(document).isEmpty());
  }

  private static List<DeclarationChecks.Opened> marks() {
    return List.of(
        new DeclarationChecks.Opened(CALC.indexOf("state"), 5, "Opened for tests by @GlassBox"));
  }

  private static OpenedAnnotationsTest.EditorDocument documentWith(String text) throws Exception {
    OpenedAnnotationsTest.EditorDocument document = new OpenedAnnotationsTest.EditorDocument();
    document.insertString(0, text, null);
    return document;
  }

  /** The descriptions of the glyphs, once one of them is {@code expected}. */
  private static List<String> awaitGlyphs(javax.swing.text.Document document, String expected)
      throws Exception {
    List<String> glyphs = List.of();
    for (int i = 0; i < 200 && !glyphs.contains(expected); i++) {
      Thread.sleep(50);
      EventQueue.invokeAndWait(() -> {});
      glyphs =
          OpenedAnnotations.attached(document).stream()
              .map(Annotation::getShortDescription)
              .toList();
    }
    return glyphs;
  }

  private FileObject file(String name) throws Exception {
    File file = new File(getWorkDir(), name);
    FileUtil.refreshFor(file);
    FileObject fileObject = FileUtil.toFileObject(FileUtil.normalizeFile(file));
    assertNotNull("no FileObject for " + file, fileObject);
    return fileObject;
  }
}
