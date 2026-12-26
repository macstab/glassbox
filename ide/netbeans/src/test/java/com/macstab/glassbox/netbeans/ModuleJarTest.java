/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.Test;

/**
 * The module jar's manifest declares a real NetBeans module, its {@code Class-Path} matches what
 * the NBM actually bundles under {@code netbeans/modules/ext/}, and the Java Hints annotation
 * processor's registration for the hints is in the jar.
 */
class ModuleJarTest {

  private static JarFile moduleJar() throws Exception {
    String path = System.getProperty("glassbox.netbeans.moduleJar");
    assertThat(path).as("glassbox.netbeans.moduleJar system property").isNotNull();
    return new JarFile(new File(path));
  }

  private static ZipFile nbm() throws Exception {
    String path = System.getProperty("glassbox.netbeans.nbmFile");
    assertThat(path).as("glassbox.netbeans.nbmFile system property").isNotNull();
    return new ZipFile(new File(path));
  }

  @Test
  void theManifestDeclaresTheModule() throws Exception {
    try (JarFile jar = moduleJar()) {
      Attributes attributes = jar.getManifest().getMainAttributes();

      assertThat(attributes.getValue("OpenIDE-Module")).isEqualTo("com.macstab.glassbox.netbeans");
      assertThat(attributes.getValue("OpenIDE-Module-Specification-Version")).isNotBlank();
      assertThat(attributes.getValue("OpenIDE-Module-Implementation-Version")).isNotBlank();
      assertThat(attributes.getValue("OpenIDE-Module-Module-Dependencies"))
          .contains("org.openide.filesystems")
          .contains("org.netbeans.spi.java.hints");
      assertThat(attributes.getValue("OpenIDE-Module-Java-Dependencies")).isEqualTo("Java > 21");
      assertThat(attributes.getValue("Class-Path"))
          .as("needs glassbox-rules, the fix engine glassbox-jdt-fixes and org.eclipse.jdt.core")
          .contains("ext/glassbox-rules.jar")
          .contains("ext/glassbox-jdt-fixes.jar")
          .contains("ext/org.eclipse.jdt.core-");
    }
  }

  @Test
  void theHintsAreRegisteredInTheGeneratedLayer() throws Exception {
    try (JarFile jar = moduleJar()) {
      String layer;
      try (var in = jar.getInputStream(jar.getEntry("META-INF/generated-layer.xml"))) {
        layer = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      }

      assertThat(layer)
          .contains("com-macstab-glassbox-netbeans-hints-OpenForTests.class")
          .contains("com-macstab-glassbox-netbeans-hints-ReflectionHint.class")
          .contains("com-macstab-glassbox-netbeans-hints-AddAudit.class")
          .contains("org-netbeans-spi-java-hints-TriggerTreeKind.annotation");
      assertThat(jar.getEntry("com/macstab/glassbox/netbeans/hints/OpenForTests.class"))
          .isNotNull();
      assertThat(jar.getEntry("com/macstab/glassbox/netbeans/hints/ReflectionHint.class"))
          .isNotNull();
      assertThat(jar.getEntry("com/macstab/glassbox/netbeans/AgentCheck.class")).isNotNull();
    }
  }

  @Test
  void findReflectionUsagesIsAnActionOfTheSourceMenu() throws Exception {
    try (JarFile jar = moduleJar()) {
      String layer = text(jar, "META-INF/generated-layer.xml");

      assertThat(layer)
          .contains("com-macstab-glassbox-netbeans-hints-FindReflectionUsages.instance")
          .contains("GlassBox: Find Reflection Usages")
          .containsPattern(
              "<folder name=\"Menu\">\\s*<folder name=\"Source\">\\s*"
                  + "<file name=\"com-macstab-glassbox-netbeans-hints-FindReflectionUsages.shadow\">");
      assertThat(
              jar.getManifest().getMainAttributes().getValue("OpenIDE-Module-Module-Dependencies"))
          .contains("org.openide.io")
          .contains("org.netbeans.modules.projectuiapi.base/1");
    }
  }

  @Test
  void theGlyphOfOpenedMembersIsRegistered() throws Exception {
    try (JarFile jar = moduleJar()) {
      Attributes attributes = jar.getManifest().getMainAttributes();
      assertThat(attributes.getValue("OpenIDE-Module-Layer"))
          .isEqualTo("com/macstab/glassbox/netbeans/layer.xml");
      String layer = text(jar, "com/macstab/glassbox/netbeans/layer.xml");
      assertThat(layer)
          .contains("<folder name=\"AnnotationTypes\">")
          .contains("url=\"opened-annotation.xml\"");
      String type = text(jar, "com/macstab/glassbox/netbeans/opened-annotation.xml");
      assertThat(type)
          .contains("name=\"com-macstab-glassbox-opened\"")
          .contains("glyph=\"nbresloc:/com/macstab/glassbox/netbeans/opened.png\"");
      assertThat(jar.getEntry("com/macstab/glassbox/netbeans/opened.png")).isNotNull();
      assertThat(text(jar, "com/macstab/glassbox/netbeans/Bundle.properties")).contains("opened=");
      assertThat(text(jar, "META-INF/services/org.netbeans.api.java.source.JavaSourceTaskFactory"))
          .contains("com.macstab.glassbox.netbeans.hints.OpenedAnnotations");
      // Both documents are well-formed XML.
      var factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
      factory.setValidating(false);
      factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
      for (String xml : java.util.List.of(layer, type)) {
        factory
            .newDocumentBuilder()
            .parse(new java.io.ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
      }
    }
  }

  private static String text(JarFile jar, String entry) throws java.io.IOException {
    assertThat(jar.getEntry(entry)).as(entry).isNotNull();
    try (var in = jar.getInputStream(jar.getEntry(entry))) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Test
  void theNbmBundlesEveryJarTheModuleClassPathNames() throws Exception {
    try (JarFile jar = moduleJar();
        ZipFile nbm = nbm()) {
      String classPath = jar.getManifest().getMainAttributes().getValue("Class-Path");

      List<String> extJarNames = new ArrayList<>();
      for (String entry : classPath.split(" ")) {
        assertThat(entry).startsWith("ext/");
        extJarNames.add(entry.substring("ext/".length()));
      }
      assertThat(extJarNames).isNotEmpty();

      for (String name : extJarNames) {
        ZipEntry entry = nbm.getEntry("netbeans/modules/ext/" + name);
        assertThat(entry).as("netbeans/modules/ext/" + name + " in the NBM").isNotNull();
      }
      assertThat(nbm.getEntry("netbeans/modules/com-macstab-glassbox-netbeans.jar")).isNotNull();
      assertThat(nbm.getEntry("netbeans/config/Modules/com-macstab-glassbox-netbeans.xml"))
          .isNotNull();
      assertThat(nbm.getEntry("Info/info.xml")).isNotNull();
    }
  }
}
