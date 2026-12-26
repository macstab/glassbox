/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.api.java.classpath.ClassPath;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;

/** {@link TestCode}, standalone: the build's policy against the {@code src/} layout fallback. */
class TestCodeTest {

  @TempDir Path dir;

  @Test
  void withoutAPolicyASourceSetBelowSrcOtherThanMainIsTest() throws Exception {
    HintTest.create(); // bootstraps the NetBeans filesystem (masterfs) FileUtil.toFileObject needs

    assertThat(TestCode.isTestFile(file("p/src/main/java/a/Main.java"))).isFalse();
    assertThat(TestCode.isTestFile(file("p/src/test/java/a/ATest.java"))).isTrue();
    assertThat(TestCode.isTestFile(file("p/src/testFixtures/java/a/Fixture.java"))).isTrue();
  }

  @Test
  void aPolicyWithTestSourceRootsOverridesTheSrcLayout() throws Exception {
    HintTest.create();
    FileObject fixture = file("p/src/testFixtures/java/a/Fixture.java");
    FileObject test = file("p/src/test/java/a/ATest.java");
    // The real "src/test/java" directory of the FileObject itself: avoids any mismatch between
    // the temp directory's path and its realpath (symlinked on macOS).
    String testRoot = test.getParent().getParent().getPath();
    Files.createDirectories(dir.resolve("p/build/glassbox"));
    Files.writeString(
        dir.resolve("p/build/glassbox/policy.json"),
        PolicyJson.write(Policy.builder().testSourceRoots(List.of(testRoot)).build()),
        StandardCharsets.UTF_8);
    FileUtil.refreshFor(dir.resolve("p").toFile());

    // Not named by the policy: main, even though the src/ layout would call it test.
    assertThat(TestCode.isTestFile(fixture)).isFalse();
    // Named by the policy: test.
    assertThat(TestCode.isTestFile(test)).isTrue();
  }

  @Test
  void theProjectsTestRootsNeverOverrideThePolicy() throws Exception {
    HintTest.create();
    FileObject root = sourceRoot();
    FileObject file = root.createData("Fixture", "java");
    Path policy = Path.of(FileUtil.toFile(root).getParent(), "build/glassbox/policy.json");
    Files.createDirectories(policy.getParent());
    Files.writeString(
        policy,
        PolicyJson.write(
            Policy.builder().testSourceRoots(List.of("/elsewhere/src/test/java")).build()),
        StandardCharsets.UTF_8);
    FileUtil.refreshFor(policy.getParent().getParent().toFile());
    QueriedTestRoots.allTest = true;
    try {
      assertThat(TestCode.isTestFile(file)).isFalse();
      assertThat(TestCode.isTestFolder(root)).isFalse();
    } finally {
      QueriedTestRoots.allTest = false;
      Files.delete(policy);
    }
  }

  @Test
  void withoutAPolicyTheProjectsTestRootsDecideWhereTheLayoutDoesNot() throws Exception {
    HintTest.create();
    FileObject root = sourceRoot();
    FileObject file = root.createData("Main", "java");
    assertThat(TestCode.isTestFile(file)).isFalse();
    QueriedTestRoots.allTest = true;
    try {
      assertThat(TestCode.isTestFile(file)).isTrue();
      assertThat(TestCode.isTestFolder(root)).isTrue();
    } finally {
      QueriedTestRoots.allTest = false;
    }
  }

  /**
   * The source root the {@code HintTest} harness gives every file, outside any {@code src/main}.
   */
  private FileObject sourceRoot() throws Exception {
    return ClassPath.getClassPath(file("p/src/main/java/a/Probe.java"), ClassPath.SOURCE)
        .getRoots()[0];
  }

  @Test
  void aFileReachedThroughASymbolicLinkIsTestWhenThePolicyNamesTheRealDirectory() throws Exception {
    HintTest.create();
    Path real = dir.toRealPath().resolve("real");
    Path testRoot = real.resolve("p/src/test/java");
    Path test = testRoot.resolve("a/ATest.java");
    Files.createDirectories(test.getParent());
    Files.writeString(test, "class ATest {}", StandardCharsets.UTF_8);
    Files.createDirectories(real.resolve("p/build/glassbox"));
    Files.writeString(
        real.resolve("p/build/glassbox/policy.json"),
        PolicyJson.write(Policy.builder().testSourceRoots(List.of(testRoot.toString())).build()),
        StandardCharsets.UTF_8);
    Path link = Files.createSymbolicLink(dir.toRealPath().resolve("link"), real);
    FileUtil.refreshFor(dir.toFile());
    FileObject viaLink =
        FileUtil.toFileObject(
            FileUtil.normalizeFile(link.resolve("p/src/test/java/a/ATest.java").toFile()));

    // NetBeans keeps the link in the path on Unix; on Windows it resolves it, so there the
    // result must hold all the more.
    if (!OS.WINDOWS.isCurrentOs()) {
      assertThat(Path.of(viaLink.getPath())).startsWith(link);
    }
    assertThat(TestCode.isTestFile(viaLink)).isTrue();
    assertThat(TestCode.isTestFolder(viaLink.getParent().getParent())).isTrue();
  }

  @Test
  void aFileOutsideTheLocalDiskIsJudgedByItsPathAlone() throws Exception {
    HintTest.create();
    FileObject memory =
        FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), "p/src/main/java/a")
            .createData("Main", "java");
    FileObject memoryTest =
        FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), "p/src/test/java/a")
            .createData("ATest", "java");

    assertThat(TestCode.isTestFile(memory)).isFalse();
    assertThat(TestCode.isTestFile(memoryTest)).isTrue();
  }

  @Test
  void aFileThatIsGoneFromTheDiskIsNotTestCodeByItsRealPath() throws Exception {
    HintTest.create();
    FileObject main = file("p/src/main/java/a/Main.java");
    // NetBeans still knows the file; its real path cannot be resolved any more.
    Files.delete(dir.resolve("p/src/main/java/a/Main.java"));

    assertThat(TestCode.isTestFile(main)).isFalse();
  }

  private FileObject file(String relative) throws Exception {
    Path path = dir.resolve(relative);
    Files.createDirectories(path.getParent());
    Files.writeString(path, "class X {}", StandardCharsets.UTF_8);
    FileUtil.refreshFor(path.toFile());
    FileObject file = FileUtil.toFileObject(FileUtil.normalizeFile(path.toFile()));
    if (file == null) {
      throw new AssertionError("no FileObject for " + path);
    }
    return file;
  }
}
