/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

class FileCacheTest {

  @TempDir Path dir;

  @Test
  void aValueIsOnlyReturnedForTheVersionItWasCachedFor() throws Exception {
    FileCache<String> cache = new FileCache<>(4);
    FileObject file = file("A.java");

    cache.put(file, 1, "one");

    assertThat(cache.get(file, 1)).isEqualTo("one");
    assertThat(cache.get(file, 2)).isNull();
  }

  @Test
  void theLeastRecentlyUsedEntryGoesWhenTheBoundIsExceeded() throws Exception {
    FileCache<String> cache = new FileCache<>(2);
    FileObject a = file("A.java");
    FileObject b = file("B.java");
    FileObject c = file("C.java");
    cache.put(a, 1, "a");
    cache.put(b, 1, "b");
    cache.get(a, 1); // a is now more recent than b

    cache.put(c, 1, "c");

    assertThat(cache.size()).isEqualTo(2);
    assertThat(cache.contains(b)).isFalse();
    assertThat(cache.contains(a)).isTrue();
    assertThat(cache.contains(c)).isTrue();
  }

  @Test
  void theEntryOfADeletedFileGoesWithTheNextPutOrPrune() throws Exception {
    FileCache<String> cache = new FileCache<>(10);
    FileObject a = file("A.java");
    FileObject b = file("B.java");
    FileObject c = file("C.java");
    cache.put(a, 1, "a");
    cache.put(b, 1, "b");
    a.delete();

    cache.put(c, 1, "c");
    assertThat(cache.contains(a)).isFalse();

    b.delete();
    cache.prune();
    assertThat(cache.size()).isEqualTo(1);
    assertThat(cache.contains(c)).isTrue();
  }

  private FileObject file(String name) throws Exception {
    HintTest.create(); // bootstraps the filesystem FileUtil.toFileObject needs
    Path path = Files.writeString(dir.resolve(name), "class X {}");
    FileUtil.refreshFor(dir.toFile());
    return FileUtil.toFileObject(FileUtil.normalizeFile(path.toFile()));
  }
}
