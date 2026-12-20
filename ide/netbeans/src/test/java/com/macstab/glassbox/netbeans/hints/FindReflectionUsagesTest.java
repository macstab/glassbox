/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import org.netbeans.api.project.Project;
import org.netbeans.junit.NbTestCase;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.openide.cookies.LineCookie;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;

/** GlassBox: Find Reflection Usages, from the open projects to the lines of the Output window. */
public class FindReflectionUsagesTest extends NbTestCase {

  private static final String REFLECTION =
      """
      package com.acme;
      import org.springframework.test.util.ReflectionTestUtils;
      class CalcTest {
        void test(Calc calc) {
          ReflectionTestUtils.setField(calc, "state", 3);
        }
      }
      """;

  private static final String MESSAGE =
      "Reflective access to 'Calc.state'; GlassBox turns it into plain Java that the compiler"
          + " checks";

  public FindReflectionUsagesTest(String name) {
    super(name);
  }

  @Override
  protected void setUp() throws Exception {
    RecordingOutput.clear();
  }

  @Override
  protected void tearDown() throws Exception {
    RecordingOutput.clear();
    OpenTestProjects.projects = new Project[0];
  }

  /** The files of the project; {@code test} must be created by the test method itself. */
  private static void projectFiles(HintTest test, boolean usesGlassBox) throws Exception {
    test.input(
            "src/main/java/com/acme/Calc.java",
            "package com.acme;\npublic class Calc { private int state; }\n")
        .input(
            "src/test/java/org/springframework/test/util/ReflectionTestUtils.java",
            """
            package org.springframework.test.util;
            public abstract class ReflectionTestUtils {
              public static void setField(Object target, String name, Object value) {}
            }
            """)
        .input("src/test/java/com/acme/CalcTest.java", REFLECTION);
    if (usesGlassBox) {
      test.input(
          "src/main/java/com/macstab/glassbox/GlassBox.java",
          "package com.macstab.glassbox;\npublic @interface GlassBox {}\n");
    }
  }

  private Project project() throws Exception {
    return TestProjects.project(file("src"), file("src/src/main/java"), file("src/src/test/java"));
  }

  public void testFindsTheReflectionInTheTestCodeOfAProjectThatUsesGlassBox() throws Exception {
    projectFiles(HintTest.create(), true);
    List<String> visited = new ArrayList<>();

    List<ReflectionUsageSearch.Found> found =
        FindReflectionUsages.search(
            List.of(project()), () -> false, file -> visited.add(file.getNameExt()));

    assertEquals(1, found.size());
    assertEquals("CalcTest.java", found.get(0).file().getNameExt());
    assertEquals(5, found.get(0).line());
    assertEquals(MESSAGE, found.get(0).message());
    assertTrue(visited.toString(), visited.contains("CalcTest.java"));
  }

  public void testAProjectWithoutGlassBoxIsNotSearched() throws Exception {
    projectFiles(HintTest.create(), false);

    assertTrue(FindReflectionUsages.search(List.of(project()), () -> false, file -> {}).isEmpty());
  }

  public void testEachUsageIsALineThatOpensItsPlace() throws Exception {
    projectFiles(HintTest.create(), true);
    List<ReflectionUsageSearch.Found> found =
        FindReflectionUsages.search(List.of(project()), () -> false, file -> {});
    RecordingOutput.LINES.add(new RecordingOutput.Line("an earlier search", null));

    FindReflectionUsages.print(found, new RecordingOutput.Writer());

    assertEquals(1, RecordingOutput.LINES.size());
    RecordingOutput.Line line = RecordingOutput.LINES.get(0);
    assertEquals(FileUtil.getFileDisplayName(found.get(0).file()) + ":5: " + MESSAGE, line.text());
    assertEquals(new FindReflectionUsages.OpenAt(found.get(0)), line.listener());
  }

  public void testWithoutOpenProjectsTheOutputSaysThereIsNothingToReplace() throws Exception {
    HintTest.create();

    FindReflectionUsages.run();

    assertEquals(
        List.of(
            new RecordingOutput.Line(
                "No reflection in test code that GlassBox can replace.", null)),
        RecordingOutput.LINES);
  }

  public void testTheSearchOfTheOpenProjectsEndsInTheOutputWindow() throws Exception {
    projectFiles(HintTest.create(), true);
    OpenTestProjects.projects = new Project[] {project()};

    FindReflectionUsages.run();

    assertEquals(1, RecordingOutput.LINES.size());
    assertTrue(
        RecordingOutput.LINES.get(0).text(),
        RecordingOutput.LINES.get(0).text().endsWith("CalcTest.java:5: " + MESSAGE));
  }

  public void testTheActionSearchesOffTheEventThread() throws Exception {
    HintTest.create();

    new FindReflectionUsages().actionPerformed(null);

    for (int i = 0; i < 200 && RecordingOutput.LINES.isEmpty(); i++) {
      Thread.sleep(50);
    }
    assertEquals(1, RecordingOutput.LINES.size());
  }

  public void testAnOutputWindowThatCannotBeResetShowsNothing() throws Exception {
    HintTest.create();
    RecordingOutput.failReset = true;

    FindReflectionUsages.run();

    assertTrue(RecordingOutput.LINES.isEmpty());
  }

  /*
   * A click on a line that names a real place opens the editor through the file's LineCookie. Not
   * tested here: building a line set opens the document with the IDE's editor settings, and once
   * they exist every later HintTest.create() in this JVM fails on their change events.
   */

  public void testAFolderOrADeletedFileOpensNothing() throws Exception {
    projectFiles(HintTest.create(), true);
    FileObject folder = file("src/src/test/java/com/acme");
    FileObject test = file("src/src/test/java/com/acme/CalcTest.java");
    test.delete();
    FindReflectionUsages.OpenAt atFolder =
        new FindReflectionUsages.OpenAt(new ReflectionUsageSearch.Found(folder, 1, MESSAGE));
    FindReflectionUsages.OpenAt atDeleted =
        new FindReflectionUsages.OpenAt(new ReflectionUsageSearch.Found(test, 5, MESSAGE));

    atFolder.outputLineSelected(null);
    atFolder.outputLineCleared(null);
    atFolder.outputLineAction(null);
    atDeleted.outputLineAction(null);

    assertNull(
        "a folder has no lines to open",
        DataObject.find(folder).getLookup().lookup(LineCookie.class));
  }

  private FileObject file(String name) throws Exception {
    File file = new File(getWorkDir(), name);
    FileUtil.refreshFor(file);
    FileObject fileObject = FileUtil.toFileObject(FileUtil.normalizeFile(file));
    assertNotNull("no FileObject for " + file, fileObject);
    return fileObject;
  }
}
