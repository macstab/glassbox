/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.beans.PropertyChangeListener;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.Icon;
import javax.swing.event.ChangeListener;

import org.netbeans.api.project.Project;
import org.netbeans.api.project.SourceGroup;
import org.netbeans.api.project.Sources;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;
import org.openide.util.lookup.Lookups;

/** Projects for tests: a directory and its Java source roots, nothing more. */
final class TestProjects {

  private TestProjects() {}

  /**
   * A project in {@code directory} whose Java source groups are {@code roots}.
   *
   * @param directory the project directory
   * @param roots its Java source roots
   * @return the project
   */
  static TestProject project(FileObject directory, FileObject... roots) {
    TestProject project = new TestProject(directory);
    Sources sources =
        new Sources() {
          @Override
          public SourceGroup[] getSourceGroups(String type) {
            if (!"java".equals(type)) {
              return new SourceGroup[0];
            }
            project.sourceQueries.incrementAndGet();
            SourceGroup[] groups = new SourceGroup[roots.length];
            for (int i = 0; i < roots.length; i++) {
              groups[i] = group(roots[i]);
            }
            return groups;
          }

          @Override
          public void addChangeListener(ChangeListener listener) {}

          @Override
          public void removeChangeListener(ChangeListener listener) {}
        };
    project.lookup = Lookups.fixed(sources);
    return project;
  }

  /** A project that counts how often its Java source groups were asked for. */
  static final class TestProject implements Project {
    private final FileObject directory;
    private Lookup lookup = Lookup.EMPTY;
    final AtomicInteger sourceQueries = new AtomicInteger();

    TestProject(FileObject directory) {
      this.directory = directory;
    }

    @Override
    public FileObject getProjectDirectory() {
      return directory;
    }

    @Override
    public Lookup getLookup() {
      return lookup;
    }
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
}
