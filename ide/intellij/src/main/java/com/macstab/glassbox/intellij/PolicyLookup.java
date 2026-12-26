/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jetbrains.annotations.Nullable;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectUtil;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.macstab.glassbox.rules.GlassBoxWorkDir;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyFiles;
import com.macstab.glassbox.rules.PolicyJson;

/**
 * Finds the GlassBox policy the build wrote for a place of the code, without a build running: the
 * file {@code policy.json} of the module, found on the real or the virtual file system.
 */
final class PolicyLookup {

  private PolicyLookup() {}

  /**
   * The policy a content root's virtual-only lookup last found, with the {@code policy.json} files
   * it was found among and their own modification stamps at the time: unchanged, the cached policy
   * is still current, whatever else changed on the virtual file system meanwhile.
   */
  record VirtualPolicy(List<VirtualFile> files, List<Long> stamps, @Nullable Policy policy) {}

  /** Held by the project, so a closed project takes its entries with it. */
  private static final Key<Map<VirtualFile, VirtualPolicy>> VIRTUAL_POLICIES =
      Key.create("glassbox.virtualPolicies");

  /** The virtual-only lookups of a project's content roots. Visible for tests. */
  static Map<VirtualFile, VirtualPolicy> virtualPolicies(Project project) {
    Map<VirtualFile, VirtualPolicy> policies = project.getUserData(VIRTUAL_POLICIES);
    if (policies == null) {
      // Two threads may each make one; the later wins and the other lookup is repeated once.
      policies = new ConcurrentHashMap<>();
      project.putUserData(VIRTUAL_POLICIES, policies);
    }
    return policies;
  }

  /**
   * The policy the build wrote, or the defaults before the first build. A content root backed by a
   * local file, such as a Gradle one-module-per-source-set import's nested {@code src/test} below
   * the project directory the build writes {@code build/glassbox/policy.json} to (a custom build
   * directory too, see {@link GlassBoxWorkDir}), asks {@link PolicyFiles#near}: the same cached
   * lookup the javac plugin and the other IDEs use, walking up from the root itself. A content root
   * the virtual file system only has (in memory, remote) walks up on the virtual file system
   * instead, never above the project base directory or the first ancestor with a build file (before
   * the first build, that walk would otherwise reach the home directory and pull it into the
   * virtual file system), cached per content root until the virtual file system changes.
   */
  static Policy of(PsiElement place) {
    return of(ModuleUtilCore.findModuleForPsiElement(place));
  }

  /** The policy of a module, see {@link #of(PsiElement)}; the defaults for none. */
  static Policy of(@Nullable Module module) {
    if (module == null) {
      return Policy.defaults();
    }
    for (VirtualFile root : ModuleRootManager.getInstance(module).getContentRoots()) {
      Path onDisk = root.getFileSystem().getNioPath(root);
      if (onDisk != null) {
        // The trailing "." makes PolicyFiles.near, which starts from a file's own directory, start
        // at onDisk itself: the virtual file system of a local root mirrors the disk below it, so
        // there is nothing left for the virtual fallback to find that this did not already see.
        Policy found = PolicyFiles.near(onDisk.resolve("."));
        if (!Policy.defaults().equals(found)) {
          return found;
        }
        continue;
      }
      Policy virtual = virtualPolicy(root, module.getProject());
      if (virtual != null) {
        return virtual;
      }
    }
    return Policy.defaults();
  }

  /**
   * The policy a content root sees only on the virtual file system, cached by the {@code
   * policy.json} files the lookup visits and their own modification stamps: an edit anywhere else
   * on the virtual file system leaves both unchanged, so it reuses the cached policy instead of
   * rereading and reparsing a file that did not change. Locating those files (cheap VFS lookups, no
   * content read) still happens on every call, so a build's first {@code policy.json}, or one
   * written to another work directory candidate, is still found without waiting for anything to
   * expire.
   */
  private static @Nullable Policy virtualPolicy(VirtualFile root, Project project) {
    List<VirtualFile> files = new ArrayList<>();
    // The directory each file was found in: the project directory its test source roots are
    // relative to.
    List<VirtualFile> projectDirs = new ArrayList<>();
    for (VirtualFile dir : ancestorsWithinProject(root, project)) {
      VirtualFile file = policyFileOf(dir);
      if (file != null) {
        files.add(file);
        projectDirs.add(dir);
      }
    }
    // The version file beside each policy is part of what the cached policy was made from.
    List<Long> stamps =
        files.stream()
            .flatMap(
                file -> java.util.stream.Stream.of(file.getModificationStamp(), versionStamp(file)))
            .toList();
    Map<VirtualFile, VirtualPolicy> policies = virtualPolicies(project);
    VirtualPolicy cached = policies.get(root);
    if (cached != null && cached.files().equals(files) && cached.stamps().equals(stamps)) {
      return cached.policy();
    }
    Policy found = null;
    for (int i = 0; i < files.size() && found == null; i++) {
      found = readPolicy(files.get(i), projectDirs.get(i));
    }
    policies.put(root, new VirtualPolicy(files, stamps, found));
    return found;
  }

  /**
   * The ancestors of {@code root}, nearest first, up to and including the project base directory or
   * the first one with a build file, whichever comes first: never further up, into directories
   * outside the project. Visible for tests.
   */
  static List<VirtualFile> ancestorsWithinProject(VirtualFile root, Project project) {
    List<VirtualFile> result = new ArrayList<>();
    VirtualFile base = ProjectUtil.guessProjectDir(project);
    for (VirtualFile dir = root; dir != null; dir = dir.getParent()) {
      result.add(dir);
      if (dir.equals(base) || hasBuildFile(dir)) {
        break;
      }
    }
    return result;
  }

  private static boolean hasBuildFile(VirtualFile dir) {
    return dir.findChild("build.gradle.kts") != null
        || dir.findChild("build.gradle") != null
        || dir.findChild("pom.xml") != null;
  }

  /**
   * The first {@code policy.json} among {@code dir}'s own work directory candidates (the same ones
   * {@link GlassBoxWorkDir#candidates} tries, on the virtual file system), {@code null} if it has
   * none.
   */
  private static @Nullable VirtualFile policyFileOf(VirtualFile dir) {
    for (VirtualFile work : virtualWorkDirs(dir)) {
      VirtualFile file = work.findChild("policy.json");
      if (file != null && !file.isDirectory()) {
        return file;
      }
    }
    return null;
  }

  /** The last version of the content of each policy file that was already warned about. */
  private static final Map<String, Long> WARNED = new ConcurrentHashMap<>();

  /** Logs once per file and content: every content root and every reparse reads the file again. */
  private static void warnOnce(VirtualFile file, String warning) {
    // One entry per file, replaced by each new version: bounded by the number of policy files, not
    // by the number of edits.
    Long previous = WARNED.put(file.getPath(), file.getModificationStamp());
    if (previous == null || previous != file.getModificationStamp()) {
      Logger.getInstance(PolicyLookup.class).warn(file.getPath() + ": " + warning);
    }
  }

  /** The project version file beside a policy file ({@link PolicyFiles#VERSION_FILE}), if any. */
  private static @Nullable VirtualFile versionFileOf(VirtualFile policyFile) {
    // Not reached today: a policy file always lies in a glassbox directory; kept so a file without
    // a parent has no version file instead of throwing.
    VirtualFile parent = policyFile.getParent();
    VirtualFile version = parent == null ? null : parent.findChild(PolicyFiles.VERSION_FILE);
    return version == null || version.isDirectory() ? null : version;
  }

  private static long versionStamp(VirtualFile policyFile) {
    VirtualFile version = versionFileOf(policyFile);
    return version == null ? -1L : version.getModificationStamp();
  }

  /**
   * {@code file}'s policy, with its test source roots resolved against {@code projectDir} as {@link
   * PolicyFiles} resolves them on disk; {@code null} if it cannot be read, the defaults if it is
   * invalid.
   */
  private static @Nullable Policy readPolicy(VirtualFile file, VirtualFile projectDir) {
    try {
      Policy policy =
          resolved(
              PolicyJson.read(VfsUtilCore.loadText(file), warning -> warnOnce(file, warning)),
              projectDir);
      VirtualFile version = versionFileOf(file);
      String text = version == null ? "" : VfsUtilCore.loadText(version).strip();
      return text.isEmpty() ? policy : policy.withProjectVersion(text);
    } catch (IOException e) {
      // Not reached in the tests: the light fixture offers no way to make a virtual file
      // unreadable;
      // an unreadable policy file counts as no policy.
      return null;
    } catch (IllegalArgumentException e) {
      return Policy.defaults();
    }
  }

  /** The policy with its test source roots, which the build writes relative, below {@code dir}. */
  private static Policy resolved(Policy policy, VirtualFile dir) {
    return policy.withTestSourceRoots(
        policy.testSourceRoots().stream()
            .map(root -> FileUtil.toCanonicalPath(dir.getPath() + "/" + root))
            .toList());
  }

  /**
   * The work directory candidates directly below {@code dir}, on the virtual file system: the
   * defaults first, then every other direct subdirectory's own {@code glassbox} directory, newest
   * (by its own timestamp) first.
   */
  private static List<VirtualFile> virtualWorkDirs(VirtualFile dir) {
    List<VirtualFile> result = new ArrayList<>();
    for (String location : GlassBoxWorkDir.DEFAULTS) {
      VirtualFile candidate = dir.findFileByRelativePath(location);
      if (candidate != null && candidate.isDirectory()) {
        result.add(candidate);
      }
    }
    List<VirtualFile> custom = new ArrayList<>();
    for (VirtualFile child : dir.getChildren()) {
      if (!child.isDirectory()) {
        continue;
      }
      VirtualFile candidate = child.findChild("glassbox");
      if (candidate != null && candidate.isDirectory() && !result.contains(candidate)) {
        custom.add(candidate);
      }
    }
    custom.sort(Comparator.comparingLong(VirtualFile::getTimeStamp).reversed());
    result.addAll(custom);
    return result;
  }
}
