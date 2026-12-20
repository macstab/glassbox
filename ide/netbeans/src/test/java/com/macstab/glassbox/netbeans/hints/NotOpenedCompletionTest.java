/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Font;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import javax.swing.JEditorPane;
import javax.swing.JTextPane;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.PlainDocument;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.netbeans.spi.editor.completion.CompletionProvider;
import org.netbeans.spi.java.classpath.support.ClassPathSupport;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

import com.macstab.glassbox.rules.Policy;

class NotOpenedCompletionTest {

  private static final String CALC =
      """
      package com.acme;
      import com.macstab.glassbox.GlassBox;
      public class Calc {
        @GlassBox private int opened;
        private int state;
        private int twice(int value) { return 2 * value; }
        public int visible;
      }
      """;

  private static final String TEST =
      """
      package com.acme.other;
      class CalcTest {
        int use(com.acme.Calc calc) { return calc.st; }
      }
      """;

  @TempDir Path dir;

  @Test
  void offersTheMembersNotOpenedYetThatMatchWhatWasTyped() throws Exception {
    Fixture fixture = new Fixture();
    int caret = TEST.indexOf("calc.st") + "calc.st".length();

    assertThat(NotOpenedCompletion.items(fixture.test, TEST, caret, fixture.project()))
        .extracting(item -> item.member().name() + item.member().parameters())
        .containsExactly("state");
    assertThat(
            NotOpenedCompletion.items(
                fixture.test, TEST, TEST.indexOf("calc.st") + "calc.".length(), fixture.project()))
        .extracting(item -> item.member().name() + item.member().parameters())
        .containsExactlyInAnyOrder("state", "twice(int)");
  }

  @Test
  void choosingAMemberOpensItLikeTheQuickFix() throws Exception {
    Fixture fixture = new Fixture();
    String chosen = TEST.replace("calc.st;", "calc.state;");

    Map<FileObject, String> texts =
        NotOpenedCompletion.opening(
            fixture.test,
            chosen,
            chosen.indexOf("calc.state") + "calc.".length(),
            fixture.project());

    assertThat(texts).containsKey(fixture.calc);
    assertThat(texts.get(fixture.calc)).contains("@GlassBox(\"\") private int state;");
  }

  @Test
  void choosingAnItemReplacesWhatWasTypedWithTheMember() throws Exception {
    Fixture fixture = new Fixture();
    int dot = TEST.indexOf("calc.st") + "calc.".length();
    NotOpenedCompletion.Item item =
        NotOpenedCompletion.items(fixture.test, TEST, dot, fixture.project()).stream()
            .filter(candidate -> candidate.member().method())
            .findFirst()
            .orElseThrow();
    JEditorPane editor = new JEditorPane();
    editor.setText(TEST);
    editor.setCaretPosition(dot + "st".length());

    item.defaultAction(editor);

    assertThat(editor.getText()).contains("return calc.twice();");
    // The caret stands between the parentheses, for the argument.
    assertThat(editor.getCaretPosition()).isEqualTo(dot + "twice(".length());
  }

  @Test
  void anItemIsGreyedAndSortedBelowJavasOwnItems() throws Exception {
    Fixture fixture = new Fixture();
    int dot = TEST.indexOf("calc.st") + "calc.".length();
    NotOpenedCompletion.Item item =
        NotOpenedCompletion.items(fixture.test, TEST, dot + "st".length(), fixture.project())
            .get(0);
    var graphics = new BufferedImage(400, 20, BufferedImage.TYPE_INT_RGB).createGraphics();
    Font font = new Font(Font.MONOSPACED, Font.PLAIN, 12);

    assertThat(item.getSortPriority()).isGreaterThan(1000);
    assertThat(item.getSortText()).hasToString("state");
    assertThat(item.getInsertPrefix()).hasToString("state");
    assertThat(item.instantSubstitution(null)).isFalse();
    assertThat(item.createDocumentationTask()).isNull();
    assertThat(item.createToolTipTask()).isNull();
    assertThat(item.getPreferredWidth(graphics, font)).isPositive();
    item.render(graphics, font, java.awt.Color.BLACK, java.awt.Color.WHITE, 400, 20, false);
  }

  @Test
  void insideAGlassBoxAnnotationTheConflictsAndVersionsReplaceWhatWasTyped() {
    String text = "class C { @GlassBox(value = \"why\", until = \"1.\") int x; }";
    int caret = text.indexOf("1.") + "1.".length();
    Policy snapshot = Policy.builder().projectVersion("1.2.0-SNAPSHOT").build();

    var items = NotOpenedCompletion.annotationItems(text, caret, snapshot);

    assertThat(items)
        .extracting(NotOpenedCompletion.AnnotationItem::text)
        .containsExactly("1.2.0", "1.3.0");
    JEditorPane editor = new JEditorPane();
    editor.setText(text);
    editor.setCaretPosition(caret);
    items.get(1).defaultAction(editor);
    assertThat(editor.getText()).isEqualTo(text.replace("\"1.\"", "\"1.3.0\""));
    assertThat(
            NotOpenedCompletion.annotationItems(
                "@GlassBox(accept = ) int x;", "@GlassBox(accept = ".length(), snapshot))
        .extracting(NotOpenedCompletion.AnnotationItem::text)
        .containsExactly("GlassBox.OVERRIDE", "GlassBox.FRAMEWORK");
    assertThat(NotOpenedCompletion.annotationItems("int x = 1;", 5, snapshot)).isEmpty();
  }

  private static final String UNTIL =
      "class C { @GlassBox(value = \"why\", until = \"1.\") int x; }";

  private static NotOpenedCompletion.AnnotationItem untilItem(int index) {
    return NotOpenedCompletion.annotationItems(
            UNTIL,
            UNTIL.indexOf("1.") + "1.".length(),
            Policy.builder().projectVersion("1.2.0-SNAPSHOT").build())
        .get(index);
  }

  @Test
  void anAnnotationItemIsSortedAboveJavasOwnItemsAndInsertsItsText() {
    NotOpenedCompletion.AnnotationItem item = untilItem(1);
    var graphics = new BufferedImage(400, 20, BufferedImage.TYPE_INT_RGB).createGraphics();
    Font font = new Font(Font.MONOSPACED, Font.PLAIN, 12);

    item.processKeyEvent(null);
    item.render(graphics, font, java.awt.Color.BLACK, java.awt.Color.WHITE, 400, 20, false);

    assertThat(item.getSortPriority()).isLessThan(1000);
    assertThat(item.getSortText()).hasToString("1.3.0");
    assertThat(item.getInsertPrefix()).hasToString("1.3.0");
    assertThat(item.instantSubstitution(null)).isFalse();
    assertThat(item.createDocumentationTask()).isNull();
    assertThat(item.createToolTipTask()).isNull();
    assertThat(item.getPreferredWidth(graphics, font)).isPositive();
  }

  @Test
  void anAnnotationItemIsOneEditInAStyledDocument() {
    JTextPane editor = new JTextPane();
    editor.setText(UNTIL);
    editor.setCaretPosition(UNTIL.indexOf("1.") + "1.".length());

    untilItem(1).defaultAction(editor);

    assertThat(editor.getText()).isEqualTo(UNTIL.replace("\"1.\"", "\"1.3.0\""));
  }

  @Test
  void anAnnotationItemForATextThatShrankMeanwhileWritesNothing() {
    JEditorPane editor = new JEditorPane();
    editor.setText("class C {}");
    editor.setCaretPosition(editor.getText().length());

    untilItem(1).defaultAction(editor);

    assertThat(editor.getText()).isEqualTo("class C {}");
  }

  @Test
  void theArgumentsOfAGlassBoxAnnotationFollowThePolicyOfTheFile() throws Exception {
    Fixture fixture = new Fixture();
    NotOpenedCompletion provider = new NotOpenedCompletion();
    JEditorPane editor = new JEditorPane();
    editor.setText("class A { @GlassBox(accept =");
    editor.getDocument().putProperty(Document.StreamDescriptionProperty, fixture.test);
    editor.setCaretPosition(editor.getText().length());

    assertThat(provider.getAutoQueryTypes(editor, "="))
        .isEqualTo(CompletionProvider.COMPLETION_QUERY_TYPE);
  }

  @Test
  void aDocumentThatCannotBeReadOffersNothing() throws Exception {
    Fixture fixture = new Fixture();
    PlainDocument unreadable =
        new PlainDocument() {
          @Override
          public String getText(int offset, int length) throws BadLocationException {
            throw new BadLocationException("unreadable", offset);
          }
        };
    unreadable.insertString(0, "class A { @GlassBox(accept =", null);
    unreadable.putProperty(Document.StreamDescriptionProperty, fixture.test);
    JEditorPane editor = new JEditorPane();
    editor.setDocument(unreadable);
    editor.setCaretPosition(unreadable.getLength());

    assertThat(new NotOpenedCompletion().getAutoQueryTypes(editor, "=")).isZero();
    assertThat(NotOpenedCompletion.itemsAt(unreadable, unreadable.getLength())).isEmpty();
  }

  @Test
  void aDocumentWithoutAFileOffersNothing() throws Exception {
    PlainDocument document = new PlainDocument();
    document.insertString(0, "class A { @GlassBox(accept =", null);

    assertThat(NotOpenedCompletion.itemsAt(document, document.getLength())).isEmpty();
  }

  @Test
  void inMainCodeOnlyTheAnnotationArgumentsAreOffered() throws Exception {
    Fixture fixture = new Fixture();
    PlainDocument document = new PlainDocument();
    String text = "class A { @GlassBox(accept = ) int x; calc.st }";
    document.insertString(0, text, null);
    document.putProperty(
        Document.StreamDescriptionProperty, org.openide.loaders.DataObject.find(fixture.calc));

    assertThat(
            NotOpenedCompletion.itemsAt(document, text.indexOf("accept = ") + "accept = ".length()))
        .extracting(item -> ((NotOpenedCompletion.AnnotationItem) item).text())
        .containsExactly("GlassBox.OVERRIDE", "GlassBox.FRAMEWORK");
    assertThat(NotOpenedCompletion.itemsAt(document, text.indexOf(" }"))).isEmpty();
  }

  @Test
  void queriesOnlyCompletionAfterADot() {
    NotOpenedCompletion provider = new NotOpenedCompletion();
    JEditorPane editor = new JEditorPane();

    assertThat(provider.getAutoQueryTypes(editor, "calc."))
        .isEqualTo(CompletionProvider.COMPLETION_QUERY_TYPE);
    assertThat(provider.getAutoQueryTypes(editor, "calc")).isZero();
    // The equals sign and the quote start a query only inside the arguments of a GlassBox
    // annotation, never in plain code, where Java's own popup would open for nothing.
    editor.setText("class A { void f() { int total =");
    editor.setCaretPosition(editor.getText().length());
    assertThat(provider.getAutoQueryTypes(editor, "=")).isZero();
    editor.setText("class A { @GlassBoxAudit(ticket = \"\") int total =");
    editor.setCaretPosition(editor.getText().length());
    assertThat(provider.getAutoQueryTypes(editor, "=")).isZero();
    editor.setText("class A { @GlassBox(accept =");
    editor.setCaretPosition(editor.getText().length());
    assertThat(provider.getAutoQueryTypes(editor, "="))
        .isEqualTo(CompletionProvider.COMPLETION_QUERY_TYPE);
    editor.setText("class A { @GlassBoxAudit(risk =");
    editor.setCaretPosition(editor.getText().length());
    assertThat(provider.getAutoQueryTypes(editor, "="))
        .isEqualTo(CompletionProvider.COMPLETION_QUERY_TYPE);
    // The editor closes the quote: the caret stands between the two.
    editor.setText("class A { @GlassBox(reason = \"\")");
    editor.setCaretPosition(editor.getText().length() - 1);
    assertThat(provider.getAutoQueryTypes(editor, "\"")).isZero();
    assertThat(provider.getAutoQueryTypes(editor, "calc")).isZero();
    assertThat(provider.createTask(CompletionProvider.COMPLETION_QUERY_TYPE, editor)).isNotNull();
    assertThat(provider.createTask(CompletionProvider.DOCUMENTATION_QUERY_TYPE, editor)).isNull();
  }

  @Test
  void findsTheDotBeforeTheCaret() {
    assertThat(NotOpenedCompletion.dotBefore("return calc.", 12)).isEqualTo(11);
    assertThat(NotOpenedCompletion.dotBefore("return calc.st", 14)).isEqualTo(11);
    assertThat(NotOpenedCompletion.dotBefore("return calc", 11)).isEqualTo(-1);
  }

  private final class Fixture {
    final FileObject mainRoot;
    final FileObject testRoot;
    final FileObject calc;
    final FileObject test;

    Fixture() throws Exception {
      HintTest.create();
      write("src/main/java/com/acme/Calc.java", CALC);
      write(
          "src/main/java/com/macstab/glassbox/GlassBox.java",
          "package com.macstab.glassbox;\n"
              + "public @interface GlassBox { String value() default \"\"; }\n");
      write("src/test/java/com/acme/other/CalcTest.java", TEST);
      mainRoot = toFileObject(dir.resolve("src/main/java"));
      testRoot = toFileObject(dir.resolve("src/test/java"));
      calc = toFileObject(dir.resolve("src/main/java/com/acme/Calc.java"));
      test = toFileObject(dir.resolve("src/test/java/com/acme/other/CalcTest.java"));
    }

    StandaloneProject project() {
      return new StandaloneProject(ClassPathSupport.createClassPath(mainRoot, testRoot), null);
    }
  }

  private void write(String relative, String content) throws Exception {
    Path file = dir.resolve(relative);
    Files.createDirectories(file.getParent());
    Files.writeString(file, content, StandardCharsets.UTF_8);
  }

  private static FileObject toFileObject(Path path) {
    FileUtil.refreshFor(path.toFile());
    FileObject file = FileUtil.toFileObject(FileUtil.normalizeFile(path.toFile()));
    if (file == null) {
      throw new AssertionError("no FileObject for " + path);
    }
    return file;
  }
}
