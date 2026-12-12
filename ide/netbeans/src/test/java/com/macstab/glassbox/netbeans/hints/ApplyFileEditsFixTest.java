/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;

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
        new Thread(
            () -> {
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
  void aFileThatIsNotOpenIsWrittenInItsEncoding()throws Exception {
    HintTest.create(); // sets up the NetBeans file system mapping of local files
    Path path = dir.resolve("Calc.java");
    Files.writeString(path, "class Calc {}\n");
    FileObject file = FileUtil.toFileObject(FileUtil.normalizeFile(path.toFile()));

    ApplyFileEditsFix.write(file, "class Calc { int ä; }\n");

    assertThat(Files.readString(path, StandardCharsets.UTF_8)).isEqualTo("class Calc { int ä; }\n");
  }
}
