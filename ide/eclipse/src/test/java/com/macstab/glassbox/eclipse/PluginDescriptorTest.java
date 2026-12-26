/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.core.commands.IHandler;
import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.junit.TestRunListener;
import org.eclipse.jdt.ui.text.java.IJavaCompletionProposalComputer;
import org.eclipse.jdt.ui.text.java.IQuickAssistProcessor;
import org.eclipse.jdt.ui.text.java.IQuickFixProcessor;
import org.eclipse.jface.text.codemining.ICodeMiningProvider;
import org.eclipse.search.ui.ISearchResultPage;
import org.eclipse.ui.IMarkerResolutionGenerator2;
import org.eclipse.ui.IStartup;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** The extensions in {@code plugin.xml} name classes of the bundle of the right kind. */
class PluginDescriptorTest {

  private static final Map<String, Class<?>> KINDS =
      Map.of(
          "quickFixProcessor", IQuickFixProcessor.class,
          "quickAssistProcessor", IQuickAssistProcessor.class,
          "javaCompletionProposalComputer", IJavaCompletionProposalComputer.class,
          "startup", IStartup.class,
          "codeMiningProvider", ICodeMiningProvider.class,
          "handler", IHandler.class,
          "markerResolutionGenerator", IMarkerResolutionGenerator2.class,
          "testRunListener", TestRunListener.class,
          "viewPage", ISearchResultPage.class);

  @Test
  void everyExtensionNamesAClassOfItsKind() throws Exception {
    var document =
        DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(Path.of("plugin.xml").toFile());
    List<String> found = new ArrayList<>();
    for (var kind : KINDS.entrySet()) {
      NodeList elements = document.getElementsByTagName(kind.getKey());
      assertThat(elements.getLength()).as(kind.getKey()).isEqualTo(1);
      String name = ((Element) elements.item(0)).getAttribute("class");
      Class<?> type = Class.forName(name);
      assertThat(kind.getValue()).isAssignableFrom(type);
      assertThat(type.getConstructor()).isNotNull();
      found.add(name);
    }
    assertThat(found).hasSize(9);
  }

  @Test
  void findReflectionUsagesIsAGlassBoxCommandInTheSearchMenuWithItsMarkerType() throws Exception {
    var document =
        DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(Path.of("plugin.xml").toFile());
    Element command = (Element) document.getElementsByTagName("command").item(0);
    Element handler = (Element) document.getElementsByTagName("handler").item(0);
    Element contribution = (Element) document.getElementsByTagName("menuContribution").item(0);
    Element resolutions =
        (Element) document.getElementsByTagName("markerResolutionGenerator").item(0);

    assertThat(command.getAttribute("name")).isEqualTo("GlassBox: Find Reflection Usages");
    assertThat(handler.getAttribute("commandId")).isEqualTo(command.getAttribute("id"));
    assertThat(contribution.getAttribute("locationURI"))
        .isEqualTo("menu:org.eclipse.search.menu?after=extraSearchGroup");
    assertThat(
            ((Element) contribution.getElementsByTagName("command").item(0))
                .getAttribute("commandId"))
        .isEqualTo(command.getAttribute("id"));
    // A marker type's id is the bundle's symbolic name and the extension's id.
    assertThat(resolutions.getAttribute("markerType")).isEqualTo(ReflectionMarkers.TYPE);
    NodeList extensions = document.getElementsByTagName("extension");
    List<String> markerTypes = new ArrayList<>();
    for (int i = 0; i < extensions.getLength(); i++) {
      Element extension = (Element) extensions.item(i);
      if ("org.eclipse.core.resources.markers".equals(extension.getAttribute("point"))) {
        markerTypes.add("com.macstab.glassbox.eclipse." + extension.getAttribute("id"));
      }
    }
    assertThat(markerTypes).containsExactly(ReflectionMarkers.TYPE);
  }

  @Test
  void theUsesPageIsRegisteredForTheResultOfTheUsesSearch() throws Exception {
    var document =
        DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(Path.of("plugin.xml").toFile());
    Element page = (Element) document.getElementsByTagName("viewPage").item(0);
    Element extension = (Element) page.getParentNode();

    assertThat(extension.getAttribute("point"))
        .isEqualTo("org.eclipse.search.searchResultViewPages");
    assertThat(page.getAttribute("searchResultClass")).isEqualTo(UsesSearchResult.class.getName());
    assertThat(page.getAttribute("class")).isEqualTo(UsesSearchPage.class.getName());
  }

  @Test
  void theQuickFixHandlesTheNotVisibleProblems() {
    assertThat(GlassBoxQuickFixProcessor.NOT_VISIBLE)
        .contains(
            IProblem.NotVisibleField,
            IProblem.NotVisibleMethod,
            IProblem.NotVisibleConstructor,
            IProblem.NotVisibleType)
        .doesNotContain(IProblem.UndefinedField, IProblem.UndefinedMethod);
  }

  @Test
  void codeOutsideTestSourcesGetsNoFixes() {
    assertThat(new GlassBoxQuickFixProcessor().hasCorrections(null, IProblem.NotVisibleField))
        .isFalse();
  }

  @Test
  void theCodeMiningFollowsJdtsCodeMiningPreference() throws Exception {
    String descriptor = java.nio.file.Files.readString(Path.of("plugin.xml"));
    assertThat(descriptor)
        .contains("org.eclipse.ui.workbench.texteditor.codeMiningProviders")
        .contains("value=\"editor_codemining_enabled\"")
        .contains("org.eclipse.jdt.internal.ui.javaeditor.JavaEditor");
  }

  @Test
  void theCodeMiningSitsAboveTheAnnotationsNotTheJavadoc() {
    String source = "class Calc {\n  /** Doc. */\n  @GlassBox private int state;\n}";
    int start = source.indexOf("/**");
    int javadocEnd = source.indexOf("*/") + 2;
    assertThat(OpenedCodeMinings.headerOffset(source, start, javadocEnd))
        .isEqualTo(source.indexOf("@GlassBox"));
    assertThat(OpenedCodeMinings.headerOffset(source, source.indexOf("@GlassBox"), -1))
        .isEqualTo(source.indexOf("@GlassBox"));
  }
}
