/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import javax.swing.text.StyledDocument;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.netbeans.spi.editor.hints.ChangeInfo;
import org.openide.cookies.EditorCookie;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;

/** The fix that adds the missing attributes, applied to the document of a file. */
class AddMissingAttributesFixTest {

  private static final String BEFORE = "class Calc { @GlassBox int a; }\n";
  private static final String AFTER = "class Calc { @GlassBox(value = \"\") int a; }\n";
  private static final int CARET = AFTER.indexOf("\"\"") + 1;

  @TempDir Path dir;

  @Test
  void theEditGoesIntoTheOpenDocumentWithTheCaretInTheFirstPlaceholder() throws Exception {
    FileObject file = file(BEFORE);
    AddMissingAttributes fix =
        new AddMissingAttributes(file, BEFORE, new AddMissingAttributes.Edit(AFTER, CARET));

    ChangeInfo info = fix.implement();

    assertThat(document(file).getText(0, document(file).getLength())).isEqualTo(AFTER);
    assertThat(info).isNotNull();
    assertThat(info.get(0).getStart().getOffset()).isEqualTo(CARET);
    assertThat(info.get(0).getFileObject()).isEqualTo(file);
  }

  @Test
  void aFileThatChangedSinceTheHintWasComputedIsLeftAlone() throws Exception {
    FileObject file = file("class Calc { @GlassBox int changed; }\n");
    AddMissingAttributes fix =
        new AddMissingAttributes(file, BEFORE, new AddMissingAttributes.Edit(AFTER, CARET));

    assertThat(fix.implement()).isNull();
    assertThat(document(file).getText(0, document(file).getLength()))
        .isEqualTo("class Calc { @GlassBox int changed; }\n");
  }

  @Test
  void aFileWithoutAnEditorIsLeftAlone() throws Exception {
    HintTest.create();
    FileObject folder = FileUtil.toFileObject(FileUtil.normalizeFile(dir.toFile()));
    AddMissingAttributes fix =
        new AddMissingAttributes(folder, BEFORE, new AddMissingAttributes.Edit(AFTER, CARET));

    assertThat(fix.implement()).isNull();
  }

  private FileObject file(String text) throws Exception {
    HintTest.create(); // sets up the NetBeans file system mapping of local files
    Path path = dir.resolve("Calc.java");
    Files.writeString(path, text);
    return FileUtil.toFileObject(FileUtil.normalizeFile(path.toFile()));
  }

  private static StyledDocument document(FileObject file) throws Exception {
    return DataObject.find(file).getLookup().lookup(EditorCookie.class).openDocument();
  }
}
