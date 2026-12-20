/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

import com.macstab.glassbox.core.LeakVerifier;
import com.macstab.glassbox.core.TestApiVerifier;
import com.macstab.glassbox.gradle.GlassBoxVerifyNoLeakTask;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Json;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.RuleId;

/**
 * The {@code verifyGlassBoxNoLeak} task the plugin registers: {@link GlassBoxVerifyNoLeakTask}, the
 * public type of its inputs, plus the check itself and the build service that tells which archives
 * this build produced, which are not part of the public API.
 */
@DisableCachingByDefault(
    because =
        "A safety check of the produced archives; cheap, and its result must not come from a cache")
public abstract class VerifyNoLeakTask extends GlassBoxVerifyNoLeakTask {

  private static final String EXACT_COPY_ONLY = "exactCopyOnly";

  /** Creates the task; Gradle instantiates it. */
  public VerifyNoLeakTask() {}

  /**
   * The archives that are part of this build, which {@link #verify()} checks in full; any other
   * archive it finds is only checked for an exact opened class.
   *
   * @return the service
   */
  @Internal
  public abstract Property<ArchivesBuiltInThisBuild> getBuiltArchives();

  /** Verifies all artifacts. */
  @TaskAction
  public void verify() {
    List<Path> originals = new ArrayList<>(FileSupport.paths(getOriginalClasses()));
    List<Path> opened = new ArrayList<>(List.of(getOpenedClasses().get().getAsFile().toPath()));
    for (Path libraries : FileSupport.paths(getLibraryClasses())) {
      originals.add(libraries.resolve("original"));
      opened.add(libraries.resolve("opened"));
    }
    // Not every registered archive task has actually run, in this build or an earlier one;
    // filtering here, when this task executes, rather than in the file collection itself, keeps
    // the check off the archives' existence (a filesystem read, unlike resolving their
    // configured location) out of the configuration cache.
    List<Path> artifacts =
        FileSupport.paths(getArtifacts()).stream().filter(Files::isRegularFile).toList();
    Path main = getMainArtifact().isPresent() ? getMainArtifact().get().getAsFile().toPath() : null;
    Policy policy =
        PolicyJson.read(
            FileSupport.read(getPolicyFile().get().getAsFile().toPath()),
            warning -> getLogger().warn("{}", warning));
    // An archive a task of this build produced is checked in full. One an earlier build left
    // behind was written from other classes than the current compiler output: a class it holds
    // that has been narrowed since looks exactly like a widened one, so it is only checked for
    // an exact copy of an opened class. The main jar is always part of this build (an input).
    ArchivesBuiltInThisBuild builtArchives = getBuiltArchives().get();
    List<Path> builtThisBuild =
        artifacts.stream()
            .filter(artifact -> artifact.equals(main) || builtArchives.isBuilt(artifact))
            .toList();
    List<Path> leftOver = artifacts.stream().filter(a -> !builtThisBuild.contains(a)).toList();
    getLogger()
        .info("GlassBox: archives built in this build, checked in full: {}", names(builtThisBuild));
    getLogger()
        .info(
            "GlassBox: archives left over from earlier builds, checked for exact opened copies"
                + " only: {}",
            names(leftOver));
    List<Diagnostic> leaks =
        new ArrayList<>(LeakVerifier.verify(originals, opened, builtThisBuild, main, policy));
    if (!leftOver.isEmpty()) {
      leaks.addAll(LeakVerifier.verifyExactCopies(originals, opened, leftOver, policy));
      leaks.sort(Diagnostic.ORDER);
    }
    // Like the full leak check, only for what this build produced: an old jar left behind may
    // hold anything and must not fail a build that never made it.
    List<Diagnostic> testApi =
        TestApiVerifier.verify(
            FileSupport.paths(getMainRuntimeClasspath()), builtThisBuild, policy);
    if (getAllowGlassBoxInMain().get()) {
      getLogger()
          .warn(
              "GlassBox: [{}] the check that GlassBox's test API and engine stay out of the main"
                  + " code is disabled (glassbox.allowGlassBoxInMain = true)",
              RuleId.GB0212);
      testApi = TestApiVerifier.asWarnings(testApi);
    }
    if (!testApi.isEmpty()) {
      leaks.addAll(testApi);
    }
    // Not checked is left out for an archive of this build whose task inputs hold nothing
    // GlassBox wrote, whether that task ran, is UP-TO-DATE or came FROM-CACHE, and for every
    // left-over archive: it is checked in full the next time its task runs, and a finding about
    // a file this build never made must not warn on every build or keep this task from being
    // UP-TO-DATE. An archive of this build that packs a copy of the opened classes keeps it.
    List<Path> quiet = new ArrayList<>(quietArchives(leaks, builtThisBuild, builtArchives));
    quiet.addAll(leftOver);
    leaks = new ArrayList<>(LeakReporting.withoutNotChecked(leaks, quietNames(artifacts, quiet)));
    writeReport(artifacts, leftOver, leaks);
    boolean fail = getFailOnLeak().get();
    if (!fail) {
      getLogger()
          .warn(
              "GlassBox: [{}] leak verification is disabled (glassbox.failOnLeak = false)",
              RuleId.GB0602);
    }
    LeakReporting.reportOrFail(getLogger(), fail, leaks);
  }

  /**
   * Whether an archive this task's last run could only check for an exact opened copy, because
   * nothing in that build produced it, is part of this build: its earlier verdict is then not
   * enough, and the task must run again to check it in full. Called by the plugin's own up-to-date
   * check.
   *
   * @return {@code true} if the last report names such an archive that is built now, or cannot be
   *     read
   */
  public boolean exactCopyOnlyArchiveIsBuiltNow() {
    Path report = getReportFile().get().getAsFile().toPath();
    if (!Files.isRegularFile(report)) {
      return false;
    }
    try {
      Object parsed = Json.parse(FileSupport.read(report));
      ArchivesBuiltInThisBuild builtArchives = getBuiltArchives().get();
      if (parsed instanceof Map<?, ?> root && root.get(EXACT_COPY_ONLY) instanceof List<?> names) {
        return names.stream()
            .anyMatch(name -> builtArchives.isBuilt(Path.of(String.valueOf(name))));
      }
      return false;
    } catch (RuntimeException e) {
      return true;
    }
  }

  /**
   * Whether this task's last run reported an archive as not checked ({@code GB0603}) or another
   * version of a library class ({@code GB0604}): a warning must show on every build, as the other
   * warnings do, not only on the one that wrote it. Called by the plugin's own up-to-date check.
   *
   * @return {@code true} if the last report holds such a finding, or cannot be read
   */
  public boolean lastRunWarned() {
    Path report = getReportFile().get().getAsFile().toPath();
    if (!Files.isRegularFile(report)) {
      return false;
    }
    try {
      return Json.parse(FileSupport.read(report)) instanceof Map<?, ?> root
          && root.get("leaks") instanceof List<?> leaks
          && leaks.stream()
              .anyMatch(leak ->
                  leak instanceof Map<?, ?> entry
                      && (RuleId.GB0603.name().equals(entry.get("rule"))
                          || RuleId.GB0604.name().equals(entry.get("rule"))));
    } catch (RuntimeException e) {
      return true;
    }
  }

  private void writeReport(List<Path> artifacts, List<Path> leftOver, List<Diagnostic> leaks) {
    Map<String, Object> root = new LinkedHashMap<>();
    root.put("format", 1);
    root.put(
        "artifacts",
        artifacts.stream().map(path -> path.getFileName().toString()).sorted().toList());
    root.put(EXACT_COPY_ONLY, leftOver.stream().map(Path::toString).sorted().toList());
    List<Object> entries = new ArrayList<>();
    for (Diagnostic leak : leaks) {
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("rule", leak.rule().name());
      entry.put("severity", leak.severity().name());
      entry.put("entry", leak.element());
      entry.put("message", leak.message());
      entries.add(entry);
    }
    root.put("leaks", entries);
    FileSupport.write(getReportFile().get().getAsFile().toPath(), Json.write(root));
  }

  /**
   * The archives whose "not checked" finding is noise. Only an archive that has such a finding is
   * asked, because the answer inspects the inputs of its task.
   */
  static List<Path> quietArchives(
      List<Diagnostic> leaks, List<Path> artifacts, ArchivesBuiltInThisBuild builtArchives) {
    return artifacts.stream()
        .filter(a -> LeakReporting.hasNotChecked(leaks, List.of(a.getFileName().toString())))
        .filter(builtArchives::hasNothingToMiss)
        .toList();
  }

  /**
   * The file names whose "not checked" finding is dropped. A finding carries only the file name, so
   * a name two archives share (a left-over one and one this build wrote, in different directories)
   * is dropped only when every archive of that name is quiet.
   */
  static List<String> quietNames(List<Path> artifacts, List<Path> quiet) {
    List<String> loud =
        artifacts.stream()
            .filter(a -> !quiet.contains(a))
            .map(a -> a.getFileName().toString())
            .toList();
    return names(quiet).stream().filter(name -> !loud.contains(name)).distinct().toList();
  }

  private static List<String> names(List<Path> artifacts) {
    return artifacts.stream().map(path -> path.getFileName().toString()).sorted().toList();
  }
}
