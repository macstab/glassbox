/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.jface.text.Document;
import org.eclipse.jface.text.contentassist.ICompletionProposal;
import org.junit.jupiter.api.Test;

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
}
