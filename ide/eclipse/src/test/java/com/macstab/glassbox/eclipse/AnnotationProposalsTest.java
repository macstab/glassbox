/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static com.macstab.glassbox.eclipse.Fakes.fake;
import static com.macstab.glassbox.eclipse.Fakes.unexpected;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.ui.text.java.ContentAssistInvocationContext;
import org.eclipse.jdt.ui.text.java.JavaContentAssistInvocationContext;
import org.eclipse.jface.text.Document;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.ITextViewer;
import org.eclipse.jface.text.contentassist.ICompletionProposal;
import org.eclipse.ui.IEditorPart;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Policy;

/** Content assist inside GlassBox annotations replaces what was typed with the suggestion. */
class AnnotationProposalsTest {

  private static final Policy SNAPSHOT = Policy.builder().projectVersion("1.2.0-SNAPSHOT").build();

  /** Applies the proposal at the {@code |} of {@code source} and returns the text. */
  private static List<String> applied(String source, Policy policy) {
    int cursor = source.indexOf('|');
    String text = source.replace("|", "");
    return AnnotationProposals.proposals(text, cursor, policy).stream()
        .map(proposal -> {
          Document document = new Document(text);
          proposal.apply(document);
          return document.get();
        })
        .toList();
  }

  @Test
  void untilReplacesTheTypedPrefixWithTheVersion() {
    assertThat(applied("@GlassBox(until = \"1.|\") int x;", SNAPSHOT))
        .containsExactly(
            "@GlassBox(until = \"1.2.0\") int x;", "@GlassBox(until = \"1.3.0\") int x;");
    assertThat(applied("@GlassBox(until = \"|\") int x;", SNAPSHOT)).hasSize(3);
  }

  @Test
  void acceptOffersTheConflictsAndShowsThemByName() {
    List<ICompletionProposal> proposals =
        AnnotationProposals.proposals(
            "@GlassBox(accept = ) int x;", "@GlassBox(accept = ".length(), Policy.defaults());

    assertThat(proposals)
        .extracting(ICompletionProposal::getDisplayString)
        .containsExactly("GlassBox.OVERRIDE", "GlassBox.FRAMEWORK");
    assertThat(applied("@GlassBox(accept = |) int x;", Policy.defaults()))
        .containsExactly(
            "@GlassBox(accept = GlassBox.OVERRIDE) int x;",
            "@GlassBox(accept = GlassBox.FRAMEWORK) int x;");
  }

  @Test
  void nothingIsProposedOutsideAGlassBoxAnnotation() {
    assertThat(applied("int x = |;", SNAPSHOT)).isEmpty();
  }

  private static final String ACCEPT = "@GlassBox(accept = ) int x;";
  private static final int IN_ACCEPT = "@GlassBox(accept = ".length();

  @Test
  void anEditorSessionGetsTheProposalsAtTheCursorAndNothingElse() {
    AnnotationProposals computer = new AnnotationProposals();
    computer.sessionStarted();

    List<ICompletionProposal> proposals =
        computer.computeCompletionProposals(javaContext(ACCEPT, IN_ACCEPT, null), null);

    assertThat(proposals)
        .extracting(ICompletionProposal::getDisplayString)
        .containsExactly("GlassBox.OVERRIDE", "GlassBox.FRAMEWORK");
    assertThat(computer.computeContextInformation(javaContext(ACCEPT, IN_ACCEPT, null), null))
        .isEmpty();
    assertThat(computer.getErrorMessage()).isNull();
    computer.sessionEnded();
  }

  @Test
  void theVersionsForUntilComeFromThePolicyTheBuildWroteForTheUnitsProject(@TempDir Path tmp)
      throws Exception {
    Path policy = tmp.resolve("build/glassbox/policy.json");
    Files.createDirectories(policy.getParent());
    Files.writeString(policy, "{\"projectVersion\": \"1.2.0-SNAPSHOT\"}");
    Path file = Files.createDirectories(tmp.resolve("src/test/java")).resolve("CalcTest.java");
    IResource resource =
        fake(
            IResource.class,
            (method, args) ->
                method.equals("getLocation")
                    ? IPath.fromOSString(file.toString())
                    : unexpected(method));
    ICompilationUnit unit =
        fake(
            ICompilationUnit.class,
            (method, args) -> method.equals("getResource") ? resource : unexpected(method));
    String source = "@GlassBox(until = \"1.\") int x;";
    int cursor = source.indexOf("1.") + 2;

    assertThat(
            new AnnotationProposals()
                .computeCompletionProposals(javaContext(source, cursor, unit), null))
        .extracting(ICompletionProposal::getDisplayString)
        .contains("1.2.0", "1.3.0");
  }

  @Test
  void aContextThatIsNoJavaEditorsOrHasNoDocumentGetsNoProposals() {
    AnnotationProposals computer = new AnnotationProposals();
    ICompilationUnit unit = fake(ICompilationUnit.class, (method, args) -> unexpected(method));

    assertThat(
            computer.computeCompletionProposals(
                new ContentAssistInvocationContext(new Document(ACCEPT), IN_ACCEPT), null))
        .isEmpty();
    assertThat(
            computer.computeCompletionProposals(new JavaContentAssistInvocationContext(unit), null))
        .isEmpty();
  }

  /** The context of a Java editor at {@code offset} of {@code text}, its unit {@code unit}. */
  private static JavaContentAssistInvocationContext javaContext(
      String text, int offset, ICompilationUnit unit) {
    IDocument document = new Document(text);
    ITextViewer viewer =
        fake(
            ITextViewer.class,
            (method, args) -> method.equals("getDocument") ? document : unexpected(method));
    IEditorPart editor = fake(IEditorPart.class, (method, args) -> unexpected(method));
    return new JavaContentAssistInvocationContext(viewer, offset, editor) {
      @Override
      public ICompilationUnit getCompilationUnit() {
        return unit;
      }
    };
  }
}
