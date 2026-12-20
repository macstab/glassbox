/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import org.eclipse.jdt.core.dom.AbstractTypeDeclaration;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.api.java.classpath.ClassPath;
import org.netbeans.modules.java.hints.test.Utilities;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.netbeans.spi.java.classpath.support.ClassPathSupport;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;
import org.openide.util.lookup.Lookups;

import com.macstab.glassbox.jdt.fixes.Openers;
import com.macstab.glassbox.rules.Policy;

/** Where {@link StandaloneProject} looks for sources, and what it makes of what it finds. */
class StandaloneProjectEnvironmentTest {

  private static final String CALC =
      "package com.acme;\npublic class Calc { private int state; }\n";

  @TempDir Path dir;

  @Test
  void theSourcePathOfAFileWithoutOneOfItsOwnIsItsProjectsRoots() throws Exception {
    HintTest.create();
    FileObject root = folder("main");

    ClassPath path = StandaloneProject.sourcePathOf(null, List.of(root));

    assertThat(path.getRoots()).containsExactly(root);
  }

  @Test
  void theRootsOfTheProjectThatOwnsAFileAreOnItsSourcePath() throws Exception {
    HintTest.create();
    write("app/src/test/java/com/acme/CalcTest.java", "package com.acme;\nclass CalcTest {}\n");
    write("app/lib/com/acme/Lib.java", "package com.acme;\npublic class Lib {}\n");
    FileObject test = file("app/src/test/java/com/acme/CalcTest.java");
    OwnedFiles.project = TestProjects.project(folder("app"), folder("app/lib"));
    try {
      assertThat(new StandaloneProject(test).declaringFile("com.acme.Lib"))
          .isEqualTo(file("app/lib/com/acme/Lib.java"));
    } finally {
      OwnedFiles.project = null;
    }
    assertThat(new StandaloneProject(test).declaringFile("com.acme.Lib")).isNull();
  }

  @Test
  void theProjectsRootsAreAskedWhetherItUsesGlassBox() throws Exception {
    HintTest.create();
    write("app/src/test/java/com/acme/CalcTest.java", "package com.acme;\nclass CalcTest {}\n");
    TestProjects.TestProject project = TestProjects.project(folder("app"), folder("app/src"));
    OwnedFiles.project = project;
    try {
      assertThat(GlassBoxProject.uses(file("app/src/test/java/com/acme/CalcTest.java"))).isFalse();
    } finally {
      OwnedFiles.project = null;
    }
    assertThat(project.sourceQueries).hasPositiveValue();
  }

  @Test
  void aSiblingModuleIsFoundWithoutASourcePathOfTheFilesOwn() throws Exception {
    HintTest.create();
    write("sibling/com/acme/Calc.java", CALC);
    FileObject classes = folder("sibling-target/classes");
    mapSources(classes, folder("sibling"));

    StandaloneProject project =
        new StandaloneProject(null, ClassPathSupport.createClassPath(classes), file -> true);

    assertThat(project.declaringFile("com.acme.Calc"))
        .isEqualTo(file("sibling/com/acme/Calc.java"));
  }

  @Test
  void theSourcesOfALibraryJarAreNoSiblingModule() throws Exception {
    HintTest.create();
    write("libsrc/com/acme/sdk/Client.java", "package com.acme.sdk;\npublic class Client {}\n");
    Path jar = dir.resolve("client.jar");
    try (var out = new java.util.jar.JarOutputStream(Files.newOutputStream(jar))) {
      out.putNextEntry(new java.util.jar.JarEntry("com/acme/sdk/Client.class"));
      out.closeEntry();
    }
    FileObject jarRoot = FileUtil.getArchiveRoot(file(jar));
    assertThat(FileUtil.toFile(jarRoot)).isNull();
    mapSources(jarRoot, folder("libsrc"));

    StandaloneProject project =
        new StandaloneProject(
            ClassPathSupport.createClassPath(folder("test")),
            ClassPathSupport.createClassPath(jarRoot),
            file -> true);

    assertThat(project.declaringFile("com.acme.sdk.Client")).isNull();
  }

  @Test
  void onlyASiblingsSourceFolderOnDiskThatIsNotTheModulesOwnCounts() throws Exception {
    HintTest.create();
    write("test/com/acme/CalcTest.java", "package com.acme;\nclass CalcTest {}\n");
    FileObject own = folder("test");
    FileObject inMemory = FileUtil.createMemoryFileSystem().getRoot();
    FileUtil.createData(inMemory, "com/acme/Calc.java");
    FileObject classes = folder("target/classes");
    mapSources(classes, own, inMemory);

    StandaloneProject project =
        new StandaloneProject(
            ClassPathSupport.createClassPath(own),
            ClassPathSupport.createClassPath(classes),
            file -> false);

    // The module's own root is no sibling without GlassBox: its files stay the module's own.
    assertThat(project.originOf(file("test/com/acme/CalcTest.java")))
        .isNotEqualTo(Openers.Origin.LIBRARY);
    assertThat(project.declaringFile("com.acme.Calc")).isNull();
  }

  @Test
  void aSourceTypeWhoseFileIsNotOnTheSourcePathCountsAsALibrary() throws Exception {
    HintTest.create();
    StandaloneProject project = new StandaloneProject(null, null, file -> true);
    CompilationUnit unit =
        project.parse("package com.acme;\npublic class Loose {}\n", "Loose.java");
    var type = ((AbstractTypeDeclaration) unit.types().get(0)).resolveBinding();

    assertThat(type.isFromSource()).isTrue();
    assertThat(project.originOf(type)).isEqualTo(Openers.Origin.LIBRARY);
  }

  @Test
  void aDeclaringFileIsParsedAgainOnceItsTextChanged() throws Exception {
    HintTest.create();
    write("main/com/acme/Calc.java", CALC);
    StandaloneProject project =
        new StandaloneProject(ClassPathSupport.createClassPath(folder("main")), null, f -> true);
    var calc = project.find("com.acme.Calc");
    int before = StandaloneProject.declaringFileParses;

    project.fork().sessionFor(calc);
    project.fork().sessionFor(calc);
    write("main/com/acme/Calc.java", CALC.replace("state", "total"));
    FileUtil.refreshFor(dir.resolve("main").toFile());
    project.fork().sessionFor(calc);

    assertThat(StandaloneProject.declaringFileParses - before).isEqualTo(2);
  }

  @Test
  void withoutASourceRootOnDiskThePolicyIsTheDefault() throws Exception {
    HintTest.create();
    FileObject inMemory = FileUtil.createMemoryFileSystem().getRoot();

    assertThat(new StandaloneProject(null, null, f -> true).policy()).isEqualTo(Policy.defaults());
    assertThat(
            new StandaloneProject(ClassPathSupport.createClassPath(inMemory), null, f -> true)
                .policy())
        .isEqualTo(Policy.defaults());
  }

  @Test
  void aTypeOfTheDefaultPackageIsFoundByNameInAFileWithoutAPackage() throws Exception {
    HintTest.create();
    write("flat/somewhere/Lone.java", "public class Lone {}\n");
    write("flat/elsewhere/Other.java", "package com.acme;\npublic class Other {}\n");
    StandaloneProject project =
        new StandaloneProject(ClassPathSupport.createClassPath(folder("flat")), null, f -> true);

    assertThat(project.declaringFile("Lone")).isEqualTo(file("flat/somewhere/Lone.java"));
    assertThat(project.declaringFile("Other")).isNull();
  }

  @Test
  void aFileThatCannotBeReadIsNotTheOneThatDeclaresAType() throws Exception {
    HintTest.create();
    write("flat/hidden/Calc.java", CALC);
    Path hidden = dir.resolve("flat/hidden/Calc.java");
    assumeTrue(
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix"),
        "no POSIX permissions on this file system");
    StandaloneProject project =
        new StandaloneProject(ClassPathSupport.createClassPath(folder("flat")), null, f -> true);
    Files.setPosixFilePermissions(hidden, PosixFilePermissions.fromString("---------"));
    try {
      assumeFalse(Files.isReadable(hidden), "running as a user that reads everything");

      assertThat(project.declaringFile("com.acme.Calc")).isNull();
    } finally {
      Files.setPosixFilePermissions(hidden, PosixFilePermissions.fromString("rw-------"));
    }
  }

  /** Answers the sources of a binary root, in front of the harness' own empty answer. */
  private static void mapSources(FileObject binaryRoot, FileObject... sourceRoots) {
    MappedSourceForBinaryQuery query = new MappedSourceForBinaryQuery();
    query.map(binaryRoot, sourceRoots);
    ((Utilities.TestLookup) Lookup.getDefault())
        .setLookupsImpl(
            Lookups.fixed(query),
            Lookups.metaInfServices(StandaloneProjectEnvironmentTest.class.getClassLoader()));
  }

  private void write(String relative, String content) throws Exception {
    Path file = dir.resolve(relative);
    Files.createDirectories(file.getParent());
    Files.writeString(file, content, StandardCharsets.UTF_8);
  }

  private FileObject folder(String relative) throws Exception {
    return file(Files.createDirectories(dir.resolve(relative)));
  }

  private FileObject file(String relative) {
    return file(dir.resolve(relative));
  }

  private static FileObject file(Path path) {
    FileUtil.refreshFor(path.toFile());
    FileObject file = FileUtil.toFileObject(FileUtil.normalizeFile(path.toFile()));
    if (file == null) {
      throw new AssertionError("no FileObject for " + path);
    }
    return file;
  }
}
