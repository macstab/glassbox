/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.roots.LibraryOrderEntry;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.OrderEntry;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;

/**
 * A module with GlassBox's annotations, main sources in {@code src}, test sources in {@code test}
 * and, for {@code @GlassBoxFor}, the library jar of {@code src/testLibrary}.
 */
public abstract class GlassBoxTestCase extends LightJavaCodeInsightFixtureTestCase {

  private static final String LIBRARY = "glassbox-test-library";

  private VirtualFile testRoot;

  /** The real JDK of the test runtime: reflection, java.lang.reflect and records resolve. */
  @Override
  protected com.intellij.testFramework.LightProjectDescriptor getProjectDescriptor() {
    return JAVA_LATEST_WITH_LATEST_JDK;
  }

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    if (usesGlassBox()) {
      addGlassBoxClasses();
    }
    testRoot = myFixture.getTempDirFixture().findOrCreateDir("test");
    PsiTestUtil.addSourceRoot(getModule(), testRoot, true);
    if (usesLibrary()) {
      Path jar = Path.of(System.getProperty("glassbox.testLibrary"));
      PsiTestUtil.addLibrary(
          getModule(), LIBRARY, jar.getParent().toString(), jar.getFileName().toString());
    }
  }

  @Override
  protected void tearDown() throws Exception {
    try {
      for (OrderEntry entry : ModuleRootManager.getInstance(getModule()).getOrderEntries()) {
        if (entry instanceof LibraryOrderEntry library
            && LIBRARY.equals(library.getLibraryName())
            && library.getLibrary() != null) {
          PsiTestUtil.removeLibrary(getModule(), library.getLibrary());
        }
      }
      PsiTestUtil.removeSourceRoot(getModule(), testRoot);
    } catch (Throwable e) {
      addSuppressedException(e);
    } finally {
      super.tearDown();
    }
  }

  /** GlassBox's annotations and enums, as the build's dependencies provide them. */
  private void addGlassBoxClasses() {
    myFixture.addClass(
        """
        package com.macstab.glassbox;
        public @interface GlassBox {
          String PACKAGE = "package";
          String OVERRIDE = "override";
          String FRAMEWORK = "framework";
          String value() default "";
          String until() default "";
          String[] accept() default {};
          String visibility() default "public";
          boolean all() default false;
          boolean fields() default false;
          boolean methods() default false;
          boolean constructors() default false;
          String[] testClasses() default {};
          String[] allow() default {};
        }
        """);
    myFixture.addClass(
        """
        package com.macstab.glassbox.api;
        public @interface GlassBoxFor {
          Class<?> type() default void.class;
          String typeName() default "";
          String[] methods() default {};
          String[] fields() default {};
          String[] constructors() default {};
          String[] types() default {};
          boolean inherited() default false;
          Access[] allow() default {};
          String reason() default "";
          Conflict[] accept() default {};
          @interface List { GlassBoxFor[] value(); }
        }
        """);
    myFixture.addClass(
        """
        package com.macstab.glassbox;
        public @interface GlassBoxAudit {
          int UNRATED = 0; int LOW = 1; int MEDIUM = 2; int HIGH = 3; int CRITICAL = 4;
          int risk() default UNRATED;
          String ticket() default "";
        }
        """);
    myFixture.addClass(
        "package com.macstab.glassbox.api; public enum Access { READ, WRITE, CALL, REFERENCE, NEW, EXTEND }");
    myFixture.addClass(
        "package com.macstab.glassbox.api; public enum Conflict { OVERRIDE, FRAMEWORK }");
  }

  /** Whether the project has GlassBox on its classpath; a project without it is left alone. */
  protected boolean usesGlassBox() {
    return true;
  }

  /** Whether the test module has the library jar (src/testLibrary: com.acme.sdk.Client). */
  protected boolean usesLibrary() {
    return false;
  }

  /** The project's policy, where the build writes it and the plugin reads it. */
  protected void policy(String json) {
    write("build/glassbox/policy.json", json);
  }

  /** Creates a file of the project, or replaces the text of an existing one. */
  protected void write(String path, String text) {
    VirtualFile existing = myFixture.findFileInTempDir(path);
    if (existing == null) {
      myFixture.addFileToProject(path, text);
      return;
    }
    try {
      com.intellij.openapi.application.WriteAction.runAndWait(
          () -> com.intellij.openapi.vfs.VfsUtil.saveText(existing, text));
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  /** Opens a test source and returns the texts of its access errors, in source order. */
  protected List<String> accessErrors(String path, String source) {
    myFixture.addFileToProject(path, source);
    myFixture.configureFromTempProjectFile(path);
    return accessErrors();
  }

  /** The texts of the access errors of the open file, in source order. */
  protected List<String> accessErrors() {
    String text = myFixture.getEditor().getDocument().getText();
    return myFixture.doHighlighting(HighlightSeverity.ERROR).stream()
        .filter(info -> info.getDescription() != null && info.getDescription().contains("access"))
        .sorted(Comparator.comparingInt(HighlightInfo::getStartOffset))
        .map(info -> text.substring(info.getStartOffset(), info.getEndOffset()))
        .toList();
  }

  /**
   * The intention whose text starts with {@code prefix}, or a failure listing the available ones.
   */
  protected IntentionAction intention(String prefix) {
    List<IntentionAction> available = myFixture.getAvailableIntentions();
    return available.stream()
        .filter(action -> action.getText().startsWith(prefix))
        .findFirst()
        .orElseThrow(() ->
            new AssertionError(
                "No intention '"
                    + prefix
                    + "' in "
                    + available.stream().map(IntentionAction::getText).toList()));
  }

  protected boolean hasIntention(String prefix) {
    return myFixture.getAvailableIntentions().stream()
        .anyMatch(a -> a.getText().startsWith(prefix));
  }

  /** The current text of a file of the project, by path below the source root. */
  protected String text(String path) {
    return myFixture.getPsiManager().findFile(myFixture.findFileInTempDir(path)).getText();
  }

  /** Moves the caret into the first occurrence of {@code marker}. */
  protected void moveCaretTo(String marker) {
    int offset = myFixture.getEditor().getDocument().getText().indexOf(marker);
    assertTrue("marker " + marker, offset >= 0);
    myFixture.getEditor().getCaretModel().moveToOffset(offset + 1);
  }
}
