/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.swing.SwingUtilities;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.Document;
import javax.swing.text.PlainDocument;
import javax.swing.text.Position;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

/** How a fix writes the new text: into the open document, or into the file. */
class ApplyFileEditsFixTest {

  @TempDir Path dir;

  @Test
  void onlyTheChangedRegionOfAnOpenDocumentIsReplaced() throws Exception {
    Document document = new PlainDocument();
    document.insertString(0, "class A {\n  private int state;\n  int other;\n}\n", null);
    Position before =
        document.createPosition(document.getText(0, document.getLength()).indexOf("class"));
    Position after =
        document.createPosition(document.getText(0, document.getLength()).indexOf("int other"));

    ApplyFileEditsFix.replaceChanged(
        document, "class A {\n  @GlassBox private int state;\n  int other;\n}\n");

    assertThat(document.getText(0, document.getLength()))
        .isEqualTo("class A {\n  @GlassBox private int state;\n  int other;\n}\n");
    // Positions outside the change keep pointing at the same text.
    assertThat(before.getOffset()).isZero();
    assertThat(document.getText(after.getOffset(), 9)).isEqualTo("int other");
  }

  @Test
  void textTypedSinceTheSnapshotStays() throws Exception {
    String snapshot = "class A {\n  int a = x.twice();\n  int b;\n}\n";
    String fixed = "class A {\n  int a = x.twice();\n  @Open int b;\n}\n";
    Document document = new DefaultStyledDocument();
    document.insertString(0, snapshot, null);
    document.insertString(snapshot.indexOf(")"), "5", null);

    ApplyFileEditsFix.replaceChanged(document, snapshot, fixed);

    assertThat(document.getText(0, document.getLength()))
        .isEqualTo("class A {\n  int a = x.twice(5);\n  @Open int b;\n}\n");
  }

  @Test
  void aFixChangeBeforeTheTypedTextKeepsItToo() throws Exception {
    String snapshot = "class A {\n  int b;\n  int a = x.twice();\n}\n";
    String fixed = "class A {\n  @Open int b;\n  int a = x.twice();\n}\n";
    Document document = new PlainDocument();
    document.insertString(0, snapshot, null);
    document.insertString(snapshot.indexOf(")"), "5", null);

    ApplyFileEditsFix.replaceChanged(document, snapshot, fixed);

    assertThat(document.getText(0, document.getLength()))
        .isEqualTo("class A {\n  @Open int b;\n  int a = x.twice(5);\n}\n");
  }

  @Test
  void aFixOverTextEditedSinceTheSnapshotWritesNothing() throws Exception {
    String snapshot = "class A {\n  int b;\n}\n";
    Document document = new PlainDocument();
    document.insertString(0, snapshot, null);
    int type = snapshot.indexOf("int");
    document.remove(type, 3);
    document.insertString(type, "byte", null);

    assertThatThrownBy(
            () -> ApplyFileEditsFix.replaceChanged(document, snapshot, "class A {\n  long b;\n}\n"))
        .isInstanceOf(java.io.IOException.class);
    assertThat(document.getText(0, document.getLength())).isEqualTo("class A {\n  byte b;\n}\n");
  }

  @Test
  void removalsAndStyledDocumentsWork() throws Exception {
    Document document = new DefaultStyledDocument();
    document.insertString(0, "a\nField f = x;\nreturn calc.state;\n", null);

    ApplyFileEditsFix.replaceChanged(document, "a\nreturn calc.state;\n");
    assertThat(document.getText(0, document.getLength())).isEqualTo("a\nreturn calc.state;\n");

    ApplyFileEditsFix.replaceChanged(document, "a\nreturn calc.state;\n");
    assertThat(document.getText(0, document.getLength())).isEqualTo("a\nreturn calc.state;\n");
  }

  @Test
  void theCaretCanBePlacedFromAnyThread() throws Exception {
    HintTest.create();
    Path path = dir.resolve("Calc.java");
    Files.writeString(path, "class Calc {}\n");
    FileObject file = FileUtil.toFileObject(FileUtil.normalizeFile(path.toFile()));
    Throwable[] failure = new Throwable[1];
    Thread worker =
        new Thread(() -> {
          try {
            ApplyFileEditsFix.placeCaret(file, 3);
          } catch (Throwable t) {
            failure[0] = t;
          }
        });

    worker.start();
    worker.join();
    SwingUtilities.invokeAndWait(() -> {});

    assertThat(failure[0]).isNull();
  }

  @Test
  void aSnapshotThatIsStillTheTextIsReplacedAsComputed() throws Exception {
    String snapshot = "class A {\n  int b;\n}\n";
    Document document = new PlainDocument();
    document.insertString(0, snapshot, null);

    ApplyFileEditsFix.replaceChanged(document, snapshot, "class A {\n  @Open int b;\n}\n");

    assertThat(document.getText(0, document.getLength()))
        .isEqualTo("class A {\n  @Open int b;\n}\n");
  }

  @Test
  void theCaretOfAFileWithoutAnEditorOrOfAGoneFileStaysPut() throws Exception {
    HintTest.create();
    Path path = dir.resolve("Calc.java");
    Files.writeString(path, "class Calc {}\n");
    FileObject file = FileUtil.toFileObject(FileUtil.normalizeFile(path.toFile()));
    FileObject folder = file.getParent();
    file.delete();
    java.util.List<Throwable> failures = new java.util.concurrent.CopyOnWriteArrayList<>();
    Thread.UncaughtExceptionHandler[] previous = new Thread.UncaughtExceptionHandler[1];
    SwingUtilities.invokeAndWait(() -> {
      previous[0] = Thread.currentThread().getUncaughtExceptionHandler();
      Thread.currentThread()
          .setUncaughtExceptionHandler((thread, failure) -> failures.add(failure));
    });
    try {
      ApplyFileEditsFix.placeCaret(folder, 0);
      ApplyFileEditsFix.placeCaret(file, 0);
      SwingUtilities.invokeAndWait(() -> {});
    } finally {
      SwingUtilities.invokeAndWait(
          () -> Thread.currentThread().setUncaughtExceptionHandler(previous[0]));
    }

    assertThat(failures).isEmpty();
  }

  @Test
  void aFileThatIsNotOpenIsWrittenInItsEncoding() throws Exception {
    HintTest.create(); // sets up the NetBeans file system mapping of local files
    Path path = dir.resolve("Calc.java");
    Files.writeString(path, "class Calc {}\n");
    FileObject file = FileUtil.toFileObject(FileUtil.normalizeFile(path.toFile()));

    ApplyFileEditsFix.write(file, "class Calc { int ä; }\n");

    assertThat(Files.readString(path, StandardCharsets.UTF_8)).isEqualTo("class Calc { int ä; }\n");
  }
}
