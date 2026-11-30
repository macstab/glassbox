/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.ui.text.java.IQuickAssistProcessor;
import org.eclipse.jdt.ui.text.java.IQuickFixProcessor;
import org.eclipse.jface.text.codemining.ICodeMiningProvider;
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
          "startup", IStartup.class,
          "codeMiningProvider", ICodeMiningProvider.class);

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
    assertThat(found).hasSize(4);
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
