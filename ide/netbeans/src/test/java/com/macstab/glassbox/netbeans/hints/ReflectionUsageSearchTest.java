/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.beans.PropertyChangeListener;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.swing.Icon;
import javax.swing.event.ChangeListener;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.api.project.Project;
import org.netbeans.api.project.SourceGroup;
import org.netbeans.api.project.Sources;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.netbeans.spi.java.classpath.support.ClassPathSupport;
import org.netbeans.spi.project.SubprojectProvider;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;
import org.openide.util.lookup.Lookups;

/** GlassBox: Find Reflection Usages lists the reflection of the test roots the rewrite replaces. */
class ReflectionUsageSearchTest {

  private static final String REFLECTION =
      """
      package com.acme;
      import org.springframework.test.util.ReflectionTestUtils;
      class %s {
        void test(Calc calc) {
          ReflectionTestUtils.setField(calc, "state", 3);
        }
      }
      """;

  @TempDir Path dir;

  @Test
  void listsEachReflectiveAccessOfTheTestRootsWithItsLine() throws Exception {
    HintTest.create();
    write(
        "src/main/java/com/acme/Calc.java",
        "package com.acme;\npublic class Calc { private int state; }\n");
    write("src/main/java/com/acme/Main.java", REFLECTION.formatted("Main"));
    write(
        "src/test/java/org/springframework/test/util/ReflectionTestUtils.java",
        """
        package org.springframework.test.util;
        public abstract class ReflectionTestUtils {
          public static void setField(Object target, String name, Object value) {}
        }
        """);
    write("src/test/java/com/acme/CalcTest.java", REFLECTION.formatted("CalcTest"));
    write("src/test/java/com/acme/PlainTest.java", "package com.acme;\nclass PlainTest {}\n");
    FileObject mainRoot = toFileObject(dir.resolve("src/main/java"));
    FileObject testRoot = toFileObject(dir.resolve("src/test/java"));

    List<ReflectionUsageSearch.Found> found =
        ReflectionUsageSearch.in(
            List.of(mainRoot, testRoot),
            file ->
                new StandaloneProject(ClassPathSupport.createClassPath(mainRoot, testRoot), null));

    assertThat(found)
        .extracting(f -> f.file().getNameExt() + ":" + f.line() + ": " + f.message())
        .containsExactly(
            "CalcTest.java:5: Reflective access to 'Calc.state'; GlassBox turns it into plain Java"
                + " that the compiler checks");
  }

  @Test
  void aFileThatIsNoJavaSourceOrCannotBeReadIsLeftOut() throws Exception {
    HintTest.create();
    write(
        "src/test/java/org/springframework/test/util/ReflectionTestUtils.java",
        """
        package org.springframework.test.util;
        public abstract class ReflectionTestUtils {
          public static void setField(Object target, String name, Object value) {}
        }
        """);
    write(
        "src/main/java/com/acme/Calc.java",
        "package com.acme;\npublic class Calc { private int state; }\n");
    write("src/test/java/com/acme/NotesTest.txt", REFLECTION.formatted("NotesTest"));
    write("src/test/java/com/acme/HiddenTest.java", REFLECTION.formatted("HiddenTest"));
    write("src/test/java/com/acme/CalcTest.java", REFLECTION.formatted("CalcTest"));
    Path hidden = dir.resolve("src/test/java/com/acme/HiddenTest.java");
    assumeTrue(
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix"),
        "no POSIX permissions on this file system");
    Files.setPosixFilePermissions(hidden, PosixFilePermissions.fromString("---------"));
    try {
      assumeFalse(Files.isReadable(hidden), "running as a user that reads everything");
      FileObject mainRoot = toFileObject(dir.resolve("src/main/java"));
      FileObject testRoot = toFileObject(dir.resolve("src/test/java"));

      List<ReflectionUsageSearch.Found> found =
          ReflectionUsageSearch.in(
              List.of(testRoot),
              file ->
                  new StandaloneProject(
                      ClassPathSupport.createClassPath(mainRoot, testRoot), null));

      assertThat(found).extracting(f -> f.file().getNameExt()).containsExactly("CalcTest.java");
    } finally {
      Files.setPosixFilePermissions(hidden, PosixFilePermissions.fromString("rw-------"));
    }
  }

  @Test
  void aFileThatFailsToParseDoesNotStopTheSearch() throws Exception {
    HintTest.create();
    write(
        "src/main/java/com/acme/Calc.java",
        "package com.acme;\npublic class Calc { private int state; }\n");
    write(
        "src/test/java/org/springframework/test/util/ReflectionTestUtils.java",
        """
        package org.springframework.test.util;
        public abstract class ReflectionTestUtils {
          public static void setField(Object target, String name, Object value) {}
        }
        """);
    write("src/test/java/com/acme/BrokenTest.java", REFLECTION.formatted("BrokenTest"));
    write("src/test/java/com/acme/CalcTest.java", REFLECTION.formatted("CalcTest"));
    FileObject mainRoot = toFileObject(dir.resolve("src/main/java"));
    FileObject testRoot = toFileObject(dir.resolve("src/test/java"));

    List<ReflectionUsageSearch.Found> found =
        ReflectionUsageSearch.in(
            List.of(testRoot),
            file -> {
              if (file.getNameExt().equals("BrokenTest.java")) {
                throw new IllegalStateException("cannot parse");
              }
              return new StandaloneProject(
                  ClassPathSupport.createClassPath(mainRoot, testRoot), null);
            });

    assertThat(found).extracting(f -> f.file().getNameExt()).containsExactly("CalcTest.java");
  }

  @Test
  void aCancelledSearchStopsAndKeepsWhatItFound() throws Exception {
    HintTest.create();
    write("src/test/java/com/acme/ATest.java", REFLECTION.formatted("ATest"));
    FileObject testRoot = toFileObject(dir.resolve("src/test/java"));
    List<String> visited = new java.util.ArrayList<>();

    List<ReflectionUsageSearch.Found> found =
        ReflectionUsageSearch.in(
            List.of(testRoot),
            file -> {
              throw new AssertionError("a cancelled search parses nothing");
            },
            () -> true,
            file -> visited.add(file.getNameExt()));

    assertThat(found).isEmpty();
    assertThat(visited).isEmpty();
  }

  @Test
  void aSearchCancelledBetweenTwoFilesKeepsWhatItFoundInTheFirst() throws Exception {
    HintTest.create();
    write(
        "src/main/java/com/acme/Calc.java",
        "package com.acme;\npublic class Calc { private int state; }\n");
    write(
        "src/test/java/org/springframework/test/util/ReflectionTestUtils.java",
        """
        package org.springframework.test.util;
        public abstract class ReflectionTestUtils {
          public static void setField(Object target, String name, Object value) {}
        }
        """);
    write("src/test/java/com/acme/ATest.java", REFLECTION.formatted("ATest"));
    write("src/test/java/com/acme/BTest.java", REFLECTION.formatted("BTest"));
    FileObject mainRoot = toFileObject(dir.resolve("src/main/java"));
    FileObject testRoot = toFileObject(dir.resolve("src/test/java"));
    List<String> visited = new java.util.ArrayList<>();

    List<ReflectionUsageSearch.Found> found =
        ReflectionUsageSearch.in(
            List.of(testRoot),
            file ->
                new StandaloneProject(ClassPathSupport.createClassPath(mainRoot, testRoot), null),
            () -> visited.size() == 1,
            file -> visited.add(file.getNameExt()));

    assertThat(visited).containsExactly("ATest.java");
    assertThat(found).extracting(f -> f.file().getNameExt()).containsExactly("ATest.java");
  }

  @Test
  void theSourceRootsOfAProjectAreItsJavaSourceGroups() throws Exception {
    HintTest.create();
    write("src/main/java/com/acme/Calc.java", "package com.acme;\nclass Calc {}\n");
    write("src/test/java/com/acme/CalcTest.java", "package com.acme;\nclass CalcTest {}\n");
    FileObject mainRoot = toFileObject(dir.resolve("src/main/java"));
    FileObject testRoot = toFileObject(dir.resolve("src/test/java"));
    Sources sources =
        new Sources() {
          @Override
          public SourceGroup[] getSourceGroups(String type) {
            return "java".equals(type)
                ? new SourceGroup[] {group(mainRoot), group(testRoot)}
                : new SourceGroup[0];
          }

          @Override
          public void addChangeListener(ChangeListener listener) {}

          @Override
          public void removeChangeListener(ChangeListener listener) {}
        };

    assertThat(ReflectionUsageSearch.sourceRoots(project(Lookups.fixed(sources))))
        .containsExactly(mainRoot, testRoot);
    assertThat(ReflectionUsageSearch.sourceRoots(project(Lookup.EMPTY))).isEmpty();
  }

  @Test
  void theSubprojectsOfEveryProjectAreSearchedOnceEach() throws Exception {
    Project shared = projectIn("shared", Lookup.EMPTY);
    Project app = projectIn("app", Lookups.singleton(subprojects(shared)));
    Project lib = projectIn("lib", Lookups.singleton(subprojects(shared)));
    Project root = projectIn("root", Lookups.singleton(subprojects(app, lib)));

    assertThat(ReflectionUsageSearch.withSubprojects(List.of(root, app)))
        .containsExactly(root, app, shared, lib);
  }

  private static SubprojectProvider subprojects(Project... projects) {
    return new SubprojectProvider() {
      @Override
      public Set<? extends Project> getSubprojects() {
        return new LinkedHashSet<>(List.of(projects));
      }

      @Override
      public void addChangeListener(ChangeListener listener) {}

      @Override
      public void removeChangeListener(ChangeListener listener) {}
    };
  }

  private Project projectIn(String name, Lookup lookup) throws Exception {
    FileObject directory = toFileObject(Files.createDirectories(dir.resolve(name)));
    return new Project() {
      @Override
      public FileObject getProjectDirectory() {
        return directory;
      }

      @Override
      public Lookup getLookup() {
        return lookup;
      }
    };
  }

  private Project project(Lookup lookup) throws Exception {
    FileObject directory = toFileObject(dir.resolve("src"));
    return new Project() {
      @Override
      public FileObject getProjectDirectory() {
        return directory;
      }

      @Override
      public Lookup getLookup() {
        return lookup;
      }
    };
  }

  private static SourceGroup group(FileObject root) {
    return new SourceGroup() {
      @Override
      public FileObject getRootFolder() {
        return root;
      }

      @Override
      public String getName() {
        return root.getPath();
      }

      @Override
      public String getDisplayName() {
        return root.getPath();
      }

      @Override
      public Icon getIcon(boolean opened) {
        return null;
      }

      @Override
      public boolean contains(FileObject file) {
        return FileUtil.isParentOf(root, file);
      }

      @Override
      public void addPropertyChangeListener(PropertyChangeListener listener) {}

      @Override
      public void removePropertyChangeListener(PropertyChangeListener listener) {}
    };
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
