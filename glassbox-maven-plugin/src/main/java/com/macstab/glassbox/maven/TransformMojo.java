/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.inject.Inject;

import org.apache.maven.artifact.DependencyResolutionRequiredException;
import org.apache.maven.execution.MavenExecutionRequest;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.DefaultDependencyResolutionRequest;
import org.apache.maven.project.DependencyResolutionException;
import org.apache.maven.project.ProjectDependenciesResolver;
import org.eclipse.aether.graph.Dependency;

import com.macstab.glassbox.core.GlassBoxTransformer;
import com.macstab.glassbox.core.LibraryReport;
import com.macstab.glassbox.core.LibraryTransformer;
import com.macstab.glassbox.core.Options;
import com.macstab.glassbox.core.Report;
import com.macstab.glassbox.core.Widening;
import com.macstab.glassbox.javac.DeclarationScanner;
import com.macstab.glassbox.rules.Declaration;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.LibraryFingerprint;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.Severity;
import com.macstab.glassbox.rules.SourceFingerprint;

/**
 * Copies {@code target/classes} to {@code target/glassbox-classes} and opens every
 * {@code @GlassBox} element in the copy; if {@code target/classes} changed by the time test
 * compilation starts, the copy is made again ({@link Refresh}). Then collects the
 * {@code @GlassBoxFor} declarations of the test sources and opens the declared classes of
 * dependencies in copies below {@code target/glassbox/libraries}. The build extension shows the
 * copies to test compilation and test execution only.
 *
 * <p>Only the compile classpath is resolved before the goal runs: {@code mvn process-classes} must
 * not need the test classes of sibling modules, which exist only after their {@code test-compile}.
 * The test classpath is resolved inside the goal, and only if a test source declares
 * {@code @GlassBoxFor}.
 */
@Mojo(
    name = "transform",
    defaultPhase = LifecyclePhase.PROCESS_CLASSES,
    requiresDependencyResolution = ResolutionScope.COMPILE,
    threadSafe = true)
public class TransformMojo extends AbstractGlassBoxMojo {

  /** The build session: builder and thread count. Package-private for the unit tests. */
  @Parameter(defaultValue = "${session}", readonly = true, required = true)
  MavenSession session;

  /**
   * Whether a build with Maven 4's concurrent builder may go on although other modules could
   * resolve this project's opened classes. Logged as a warning on every build.
   */
  @Parameter(property = "glassbox.allowConcurrentBuilder", defaultValue = "false")
  private boolean allowConcurrentBuilder;

  /** The content of the compiler output when {@link #open()} last read it. */
  private byte[] classesDigest;

  /** Resolves the test classpath, only when a {@code @GlassBoxFor} declaration needs it. */
  private final ProjectDependenciesResolver resolver;

  /**
   * Creates the mojo; Maven instantiates it.
   *
   * @param resolver resolves the test classpath on demand
   */
  @Inject
  public TransformMojo(ProjectDependenciesResolver resolver) {
    this.resolver = resolver;
  }

  @Override
  public void execute() throws MojoExecutionException, MojoFailureException {
    if (skip) {
      getLog().info("GlassBox: skipped (glassbox.skip)");
      project.setContextValue(ContextKeys.TRANSFORM_SKIPPED, Boolean.TRUE);
      return;
    }
    if (!Boolean.TRUE.equals(project.getContextValue(ContextKeys.ACTIVE))) {
      requireNotSkippedByTheExtension("transform");
      throw new MojoFailureException(
          "GlassBox: the build extension is needed to show the opened classes to the tests. Add"
              + " <extensions>true</extensions> to the glassbox-maven-plugin declaration.");
    }
    checkConcurrentBuilder();
    open();
    project.setContextValue(ContextKeys.REFRESH, (Refresh) this::refreshIfChanged);
  }

  /**
   * Opens the compiler output again if it changed since {@link #open()} read it, and tells whether
   * it did; {@link OutputDirectorySwitch} calls it, through {@link ContextKeys#REFRESH}, when test
   * compilation starts.
   */
  @FunctionalInterface
  interface Refresh {
    boolean ifChanged() throws MojoExecutionException, MojoFailureException;
  }

  /**
   * A plugin bound to {@code process-classes} after this goal, such as {@code jandex-maven-plugin}
   * or a JPA enhancer, writes to the compiler output after the copy was taken. When test
   * compilation starts, the classes are as the main artifact will hold them: if their content
   * changed since, the copy is taken and opened again, so the tests see them as they are, whatever
   * order the POM declares the plugins in.
   */
  private boolean refreshIfChanged() throws MojoExecutionException, MojoFailureException {
    Path input = Path.of(project.getBuild().getOutputDirectory());
    if (Arrays.equals(classesDigest, digest(input))) {
      return false;
    }
    getLog()
        .info(
            "GlassBox: "
                + location(project.getBasedir().toPath(), input)
                + " changed after glassbox:transform ran (a plugin later in process-classes wrote"
                + " to it); opening it again for the tests.");
    open();
    return true;
  }

  /**
   * The content of every file below {@code classes}, relative path and bytes in path order; an
   * empty digest for a directory that does not exist.
   */
  static byte[] digest(Path classes) throws MojoExecutionException {
    MessageDigest digest = sha256();
    if (Files.isDirectory(classes)) {
      try (Stream<Path> files = Files.walk(classes)) {
        for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
          byte[] content = Files.readAllBytes(file);
          digest.update(location(classes, file).getBytes(StandardCharsets.UTF_8));
          digest.update(
              ByteBuffer.allocate(1 + Long.BYTES).put((byte) 0).putLong(content.length).array());
          digest.update(content);
        }
      } catch (IOException | UncheckedIOException e) {
        throw new MojoExecutionException("GlassBox: cannot read " + classes, e);
      }
    }
    return digest.digest();
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("every JDK has SHA-256", e);
    }
  }

  /**
   * Copies the compiler output, opens the copy and the {@code @GlassBoxFor} libraries, and records
   * the content it read, for {@link #refreshIfChanged()}.
   */
  private void open() throws MojoExecutionException, MojoFailureException {
    Path input = Path.of(project.getBuild().getOutputDirectory());
    // Before the copy reads it: a change while it runs shows up as a change, never as none.
    classesDigest = digest(input);
    Path output = openedClasses.toPath();
    Path report = workDirectory.toPath().resolve("report.json");
    Path basedir = project.getBasedir().toPath();
    List<Path> sourceRoots = paths(project.getCompileSourceRoots());
    Policy policy = policy();
    try {
      Report result =
          GlassBoxTransformer.transform(
              input, output, new Options(policy, classpath(input), sourceRoots));
      Files.createDirectories(report.getParent());
      Files.writeString(report, result.toJson(), StandardCharsets.UTF_8);
      Path access = accessDirectory().toPath().resolve("opened-main.json");
      Files.createDirectories(access.getParent());
      Files.writeString(access, result.opened().toJson(), StandardCharsets.UTF_8);
      SourceFingerprint.Fingerprint fingerprint = fingerprint(basedir, sourceRoots);
      Path location = workDirectory.toPath().resolve("opened-classes.location");
      Files.createDirectories(location.getParent());
      Files.writeString(
          location,
          SourceFingerprint.write(location(basedir, output), fingerprint),
          StandardCharsets.UTF_8);
      log(result, report);
      if (result.hasErrors()) {
        throw new MojoFailureException(
            "GlassBox: found "
                + result.diagnostics(Severity.ERROR).size()
                + " error(s):\n  "
                + result.diagnostics(Severity.ERROR).stream()
                    .map(Diagnostic::format)
                    .collect(Collectors.joining("\n  "))
                + "\nReport: "
                + report);
      }
      project.setContextValue(ContextKeys.OPENED_CLASSES, output.toString());
      openLibraries(input);
    } catch (IOException e) {
      throw new MojoExecutionException("GlassBox: cannot write the report " + report, e);
    }
  }

  /**
   * Maven 4's concurrent builder ({@code -b concurrent}) builds other modules while this one
   * compiles and runs its tests. They resolve this project through the project artifact's file,
   * which {@code compile} sets to the compiler output; without that file Maven falls back to {@code
   * project.build.outputDirectory}, which shows the opened classes to the tests at that moment.
   */
  private void checkConcurrentBuilder() throws MojoFailureException {
    MavenExecutionRequest request = session.getRequest();
    int threads = Math.min(request.getDegreeOfConcurrency(), session.getProjects().size());
    File file = project.getArtifact() == null ? null : project.getArtifact().getFile();
    // The extension's own detection: Maven 4 and its concurrent builder, nothing else.
    if (project.getContextValue(ContextKeys.CONCURRENT_SESSION) == null
        || threads < 2
        || (file != null && file.exists())
        || !hasClasses()) {
      return;
    }
    String message =
        "Maven builds this reactor with the concurrent builder (-b concurrent) on "
            + threads
            + " threads, and the artifact of "
            + project.getArtifactId()
            + " has no file, so other modules would read its classes from the output directory,"
            + " which shows the opened classes while tests compile and run. Build without"
            + " -b concurrent (-T alone is safe)";
    if (!allowConcurrentBuilder) {
      throw new MojoFailureException(
          "GlassBox: " + message + ", or set glassbox.allowConcurrentBuilder=true to accept it.");
    }
    getLog().warn("GlassBox: " + message + "; accepted by glassbox.allowConcurrentBuilder.");
  }

  /**
   * Whether other modules could read classes of this project: not for pom packaging (the parent
   * that declares the plugin), and not while the output directory holds no class (a test-only
   * module).
   */
  private boolean hasClasses() {
    Path classes = Path.of(project.getBuild().getOutputDirectory());
    if ("pom".equals(project.getPackaging()) || !Files.isDirectory(classes)) {
      return false;
    }
    try (Stream<Path> files = Files.walk(classes)) {
      return files.anyMatch(file -> file.getFileName().toString().endsWith(".class"));
    } catch (IOException e) {
      return true;
    }
  }

  /**
   * Opens the classes the test sources declare with {@code @GlassBoxFor}, and records what the
   * copies were made from ({@link LibraryFingerprint}) next to them, for the IDE support to check.
   *
   * <p>The test sources are hashed first, before the scan reads them: a save in between shows up as
   * stale, never as fresh. Everything runs inside this one goal, in {@code process-classes} by
   * default, which is before {@code generate-test-sources}: it sees the test source roots the
   * project has at that point, and a root another plugin adds in a later phase is not scanned.
   */
  private void openLibraries(Path mainClasses)
      throws IOException, MojoExecutionException, MojoFailureException {
    Path basedir = project.getBasedir().toPath();
    SourceFingerprint.Fingerprint testSources =
        LibraryFingerprint.testSources(
            basedir,
            Path.of(project.getBuild().getDirectory()),
            paths(project.getTestCompileSourceRoots()));
    List<Path> roots = new ArrayList<>();
    List<Path> sources = new ArrayList<>();
    for (String root : project.getTestCompileSourceRoots()) {
      Path dir = Path.of(root);
      if (Files.isDirectory(dir)) {
        roots.add(dir);
        try (Stream<Path> files = Files.walk(dir)) {
          files.filter(file -> file.toString().endsWith(".java")).sorted().forEach(sources::add);
        }
      }
    }
    Charset encoding = CompilerSettings.encoding(session, project);
    List<Path> classpath = List.of();
    List<Declaration> declarations = List.of();
    if (declaresGlassBoxFor(sources, encoding)) {
      classpath = testClasspath();
      declarations =
          DeclarationScanner.scan(
              roots, sources, classpath, encoding, CompilerSettings.sourceLevel(session, project));
    }
    Path report = workDirectory.toPath().resolve("libraries.json");
    LibraryReport result =
        LibraryTransformer.transform(
            declarations,
            classpath,
            List.of(mainClasses),
            workDirectory.toPath().resolve("libraries"),
            Options.defaults().withPolicy(policy()).withSourceRoots(roots));
    Files.writeString(report, result.toJson(), StandardCharsets.UTF_8);
    Files.writeString(
        accessDirectory().toPath().resolve("opened-test.json"),
        result.opened().toJson(),
        StandardCharsets.UTF_8);
    for (Diagnostic warning : result.diagnostics(Severity.WARN)) {
      getLog().warn("GlassBox: " + warning.format());
    }
    if (result.hasErrors()) {
      throw new MojoFailureException(
          "GlassBox: found "
              + result.diagnostics(Severity.ERROR).size()
              + " error(s) in @GlassBoxFor declarations:\n  "
              + result.diagnostics(Severity.ERROR).stream()
                  .map(Diagnostic::format)
                  .collect(Collectors.joining("\n  "))
              + "\nReport: "
              + report);
    }
    Map<String, String> replaced = new LinkedHashMap<>();
    for (LibraryReport.Replacement replacement : result.replacements()) {
      replaced.put(
          replacement.original().toAbsolutePath().toString(),
          replacement.copy().toAbsolutePath().toString());
    }
    Path fingerprint =
        workDirectory.toPath().resolve("libraries").resolve(LibraryFingerprint.FILE_NAME);
    Files.createDirectories(fingerprint.getParent());
    Files.writeString(
        fingerprint,
        LibraryFingerprint.of(
                basedir,
                testSources,
                SourceFingerprint.policyBytes(policyFile().toPath()),
                result.replacements().stream().map(LibraryReport.Replacement::original).toList(),
                declarations)
            .write(),
        StandardCharsets.UTF_8);
    project.setContextValue(ContextKeys.REPLACED_ENTRIES, replaced);
    project.setContextValue(
        ContextKeys.LIBRARIES,
        workDirectory.toPath().resolve("libraries").toAbsolutePath().toString());
    getLog()
        .info(
            "GlassBox: "
                + declarations.size()
                + " @GlassBoxFor declaration(s), "
                + result.widenings().size()
                + " element(s) opened in "
                + replaced.size()
                + " dependency copies");
  }

  /**
   * Whether any test source mentions {@code GlassBoxFor}, as simple or qualified name: the cheap
   * test that keeps the test classpath unresolved in a build without such a declaration.
   */
  private static boolean declaresGlassBoxFor(List<Path> sources, Charset encoding)
      throws IOException {
    for (Path source : sources) {
      if (new String(Files.readAllBytes(source), encoding).contains("GlassBoxFor")) {
        return true;
      }
    }
    return false;
  }

  /**
   * The resolved dependencies of the test scope, in the order Maven puts them on a test classpath;
   * this project's own output directories are not among them.
   */
  private List<Path> testClasspath() throws MojoExecutionException {
    try {
      DefaultDependencyResolutionRequest request =
          new DefaultDependencyResolutionRequest(project, session.getRepositorySession());
      List<Path> classpath = new ArrayList<>();
      for (Dependency dependency : resolver.resolve(request).getResolvedDependencies()) {
        File file = dependency.getArtifact().getFile();
        if (file != null) {
          classpath.add(file.toPath());
        }
      }
      return classpath;
    } catch (DependencyResolutionException e) {
      throw new MojoExecutionException(
          "GlassBox: the test classpath is needed for the @GlassBoxFor declarations and cannot be"
              + " resolved: "
              + e.getMessage(),
          e);
    }
  }

  private List<Path> classpath(Path outputDirectory) throws MojoExecutionException {
    try {
      List<Path> classpath = new ArrayList<>();
      for (String element : project.getCompileClasspathElements()) {
        Path path = Path.of(element);
        if (!path.equals(outputDirectory)) {
          classpath.add(path);
        }
      }
      return classpath;
    } catch (DependencyResolutionRequiredException e) {
      throw new MojoExecutionException("GlassBox: the compile classpath is not resolved", e);
    }
  }

  private static List<Path> paths(List<String> paths) {
    return paths.stream().map(Path::of).toList();
  }

  /**
   * {@code fingerprint}'s snapshot, handed over through the project's context value if that goal
   * ran in this very process; else the fingerprint taken now, over whatever {@code compile} already
   * read. The context value is never read back from a different build, so a build that binds only
   * {@code transform} (for example a concurrent reactor without the project artifact's file yet),
   * or one that ran {@code fingerprint} earlier but not in this build, always falls back here
   * instead of reusing another build's leftover state. The fallback keeps working at the
   * pre-existing limit docs/ide.md describes: a save landing between compilation and this goal is
   * not detected until the next build.
   *
   * <p>A root {@code sourceRoots} has that the handed-over snapshot does not — added after {@code
   * fingerprint} ran, for example by {@code build-helper-maven-plugin} bound to {@code compile} or
   * to {@code process-sources} after it — falls back the same way, over every current root, so that
   * root's files are fingerprinted at all; the roots {@code fingerprint} already covered keep their
   * before-compile snapshot only when none is late.
   */
  private SourceFingerprint.Fingerprint fingerprint(Path basedir, List<Path> sourceRoots) {
    Object handed = project.getContextValue(ContextKeys.FINGERPRINT);
    if (handed instanceof SourceFingerprint.Fingerprint fingerprint) {
      List<String> lateRoots = lateRoots(basedir, sourceRoots, fingerprint.roots());
      if (lateRoots.isEmpty()) {
        return fingerprint;
      }
      getLog()
          .info(
              "GlassBox: "
                  + String.join(", ", lateRoots)
                  + " was added as a compile source root after glassbox:fingerprint ran;"
                  + " fingerprinting every root at transform time, after compilation, instead.");
    }
    // policy.json and project.version themselves, the way OpenedCopies reads them to decide
    // staleness later: recomputing policy() here instead could disagree with the file on disk,
    // since test source roots other plugins add between PolicyMojo's initialize and this phase
    // would change its output. Empty if transform runs without policy bound (for example a test
    // isolating this goal): the one rule OpenedCopies applies to missing files too.
    byte[] policyBytes = openedPolicyBytes();
    return SourceFingerprint.of(
        basedir, Path.of(project.getBuild().getDirectory()), sourceRoots, policyBytes);
  }

  /**
   * The current, non-generated roots of {@code sourceRoots} that {@code recordedRoots} (relative to
   * {@code basedir}, as {@link SourceFingerprint} records them) does not have.
   */
  private List<String> lateRoots(Path basedir, List<Path> sourceRoots, List<String> recordedRoots) {
    Path buildDir = Path.of(project.getBuild().getDirectory());
    List<String> late = new ArrayList<>();
    for (Path root : sourceRoots) {
      // The roots SourceFingerprint.of itself excludes, so a root legitimately absent from the
      // snapshot for that reason is never mistaken for a late one.
      if (SourceFingerprint.generated(basedir, buildDir, root)) {
        continue;
      }
      String relative = location(basedir, root);
      if (!recordedRoots.contains(relative)) {
        late.add(relative);
      }
    }
    return late;
  }

  private void log(Report result, Path report) {
    for (Diagnostic warning : result.diagnostics(Severity.WARN)) {
      getLog().warn("GlassBox: " + warning.format());
    }
    for (Diagnostic info : result.diagnostics(Severity.INFO)) {
      getLog().info("GlassBox: " + info.format());
    }
    for (Widening widening : result.widenings()) {
      getLog()
          .debug(
              "GlassBox: opened "
                  + widening.element()
                  + " ("
                  + widening.from().keyword()
                  + " -> "
                  + widening.to().keyword()
                  + ")");
    }
    getLog()
        .info(
            "GlassBox: "
                + result.widenings().size()
                + " element(s) opened in "
                + result.stats().rewritten()
                + " of "
                + result.stats().classes()
                + " classes in "
                + result.durationNanos() / 1_000_000
                + " ms, report "
                + report);
  }
}
