/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.core.internal.AccessSummary;
import com.macstab.glassbox.core.internal.ClassStructure;
import com.macstab.glassbox.core.internal.OpenedMarker;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;

/**
 * Proves that no opened class reached a produced artifact ({@link RuleId#GB0601}).
 *
 * <p>For every class entry of every archive, at any nesting depth ({@code outer.jar!/BOOT-INF/lib/
 * inner.jar!/com/acme/Foo.class}):
 *
 * <ul>
 *   <li>its bytes must not be identical to an opened class, wherever in the archive it is found,
 *   <li>a class file with the simple name and member shape of an opened class (its field and method
 *       names and descriptors, with package names stripped, so relocation does not hide it) must
 *       not have wider access flags than that class's compiler output,
 *   <li>in the main artifact, a class that exists in the compiler output, or a relocated copy of
 *       one, must not grant more access than the compiler output: wider visibility, a dropped
 *       {@code final} or dropped {@code PermittedSubclasses}. A class a packaging tool merely
 *       rewrote (a shade or shadow plugin relocating the packages it references) is accepted;
 *       {@code module-info.class} is excluded, because packaging tools add attributes to it.
 * </ul>
 *
 * <p>A class of an opened library ({@link LibraryTransformer}) is not the project's own: the
 * archive may hold another version of the library. It is a leak only if it is GlassBox's copy:
 * identical bytes, the marker, or the original but for what opening changes (the marker removed,
 * debug information stripped; {@link ClassStructure}). Another class file with wider access than
 * the test version is reported as {@link RuleId#GB0604}, a warning.
 *
 * <p>Entries below {@code BOOT-INF/classes/} and {@code WEB-INF/classes/}, and {@code
 * META-INF/versions/<N>/} prefixes, are stripped before comparison, so Spring Boot jars and wars
 * and multi-release jars are covered.
 *
 * <p>Only zip-based archives are read. A file that exists but is not a zip-based archive, or a
 * nested archive that cannot be read as one, is reported as not checked ({@link RuleId#GB0603}); a
 * missing artifact is skipped.
 */
public final class LeakVerifier {

  private static final List<String> CLASS_ROOTS = List.of("BOOT-INF/classes/", "WEB-INF/classes/");
  private static final Pattern MULTI_RELEASE_PREFIX = Pattern.compile("^META-INF/versions/\\d+/");
  private static final List<String> NESTED_ARCHIVE_SUFFIXES =
      List.of(".jar", ".war", ".ear", ".rar", ".jmod", ".zip");
  private static final int MAX_NESTING_DEPTH = 8;
  private static final byte[] MARKER_NAME =
      OpenedMarker.SIMPLE_NAME.getBytes(StandardCharsets.UTF_8);
  private static final String READABLE_ARCHIVES =
      "only zip-based jar, war, ear, rar, jmod and zip are read";

  /**
   * Starts the message of a main artifact class that grants more access than the compiler output.
   */
  static final String MAIN_ARTIFACT_WIDENED =
      "the main artifact contains a class that grants more access than the compiler output: ";

  private static final String LEAK_HEADER =
      "GlassBox: opened classes leaked into produced artifacts:";
  private static final String MAIN_WIDENED_HEADER =
      "GlassBox: the main artifact grants more access than the compiler output:";

  private static final String OTHER_VERSION_HEADER =
      "GlassBox: the archive packs another version of a class than the tests use:";

  private LeakVerifier() {}

  /**
   * Formats findings (everything but {@link RuleId#GB0603}) for a build failure or warning: opened
   * classes that leaked under one header, main artifact classes that grant more access than the
   * compiler output under another, and another version of a library class ({@link RuleId#GB0604})
   * under a third, so the header never claims a leak of opened classes when none leaked.
   *
   * @param findings the findings, in report order
   * @return one message per header that has findings; empty if there are none
   */
  public static List<String> describeFindings(List<Diagnostic> findings) {
    List<Diagnostic> widened =
        findings.stream().filter(d -> d.message().startsWith(MAIN_ARTIFACT_WIDENED)).toList();
    List<Diagnostic> versions = findings.stream().filter(d -> d.rule() == RuleId.GB0604).toList();
    List<Diagnostic> leaked =
        findings.stream().filter(d -> !widened.contains(d) && !versions.contains(d)).toList();
    List<String> messages = new ArrayList<>();
    if (!leaked.isEmpty()) {
      messages.add(LEAK_HEADER + format(leaked));
    }
    if (!widened.isEmpty()) {
      messages.add(MAIN_WIDENED_HEADER + format(widened));
    }
    if (!versions.isEmpty()) {
      messages.add(OTHER_VERSION_HEADER + format(versions));
    }
    return messages;
  }

  private static String format(List<Diagnostic> diagnostics) {
    return diagnostics.stream().map(d -> "\n  " + d.format()).collect(Collectors.joining());
  }

  /**
   * Verifies artifacts.
   *
   * @param originalDirs the compiler output of the main code
   * @param transformedDir the output of {@link GlassBoxTransformer}
   * @param artifacts the produced jar, war or zip files to check; missing files are skipped
   * @param mainArtifact the main jar, in which no class may grant more access than the compiler
   *     output; may be {@code null}
   * @param policy the policy that decides the severity of {@link RuleId#GB0601}
   * @return the leaks found, ordered by artifact and entry
   */
  public static List<Diagnostic> verify(
      List<Path> originalDirs,
      Path transformedDir,
      List<Path> artifacts,
      @Nullable Path mainArtifact,
      Policy policy) {
    return verify(originalDirs, List.of(transformedDir), artifacts, mainArtifact, policy);
  }

  /**
   * Verifies artifacts against several opened class trees, for example the opened main classes and
   * the opened library classes ({@link LibraryTransformer} writes the opened library classes and
   * their originals to separate directories).
   *
   * @param originalDirs the original classes: the compiler output and the original library classes
   * @param openedDirs the opened classes
   * @param artifacts the produced jar, war or zip files to check; missing files are skipped
   * @param mainArtifact the main jar, in which no class may grant more access than the compiler
   *     output; may be {@code null}
   * @param policy the policy that decides the severity of {@link RuleId#GB0601}
   * @return the leaks found, ordered by artifact and entry
   */
  public static List<Diagnostic> verify(
      List<Path> originalDirs,
      List<Path> openedDirs,
      List<Path> artifacts,
      @Nullable Path mainArtifact,
      Policy policy) {
    return verify(originalDirs, openedDirs, artifacts, mainArtifact, policy, false);
  }

  /**
   * Verifies artifacts only for an exact opened class: an entry whose bytes are identical to an
   * opened class, at any path and nesting depth. Neither the widening rule nor the main artifact's
   * rule (no class grants more access) is applied. For an artifact that was not produced from the
   * classes given here, for example one left over from an earlier build: its copy of a class that
   * has been narrowed since is no leak of the current opened class, but looks exactly like a
   * widened one. A copy that carries the opened marker is found at any path and nesting depth, also
   * relocated; an unmarked relocated copy is not found, for the same reason: it is
   * indistinguishable from a relocated copy of an older, wider original.
   *
   * @param originalDirs the original classes: the compiler output and the original library classes
   * @param openedDirs the opened classes
   * @param artifacts the jar, war or zip files to check; missing files are skipped
   * @param policy the policy that decides the severity of {@link RuleId#GB0601}
   * @return the leaks found, ordered by artifact and entry
   */
  public static List<Diagnostic> verifyExactCopies(
      List<Path> originalDirs, List<Path> openedDirs, List<Path> artifacts, Policy policy) {
    return verify(originalDirs, openedDirs, artifacts, null, policy, true);
  }

  private static List<Diagnostic> verify(
      List<Path> originalDirs,
      List<Path> openedDirs,
      List<Path> artifacts,
      @Nullable Path mainArtifact,
      Policy policy,
      boolean exactCopiesOnly) {
    Map<String, byte[]> originals = new TreeMap<>();
    Set<String> ownOriginals = new HashSet<>();
    Set<String> libraries = new HashSet<>();
    for (Path dir : originalDirs) {
      Map<String, byte[]> classes = classes(dir);
      originals.putAll(classes);
      (isLibraryDirectory(dir, LibraryTransformer.ORIGINAL_DIRECTORY, originalDirs, openedDirs)
              ? libraries
              : ownOriginals)
          .addAll(classes.keySet());
    }
    libraries.removeAll(ownOriginals);
    Map<String, byte[]> opened = new TreeMap<>();
    for (Path dir : openedDirs) {
      classes(dir)
          .forEach((name, bytes) -> {
            byte[] original = originals.get(name);
            if (original != null && !Arrays.equals(original, bytes)) {
              opened.put(name, bytes);
            }
          });
    }
    Catalog catalog = Catalog.of(originals, opened, libraries, exactCopiesOnly);
    Diagnostics diagnostics = new Diagnostics(policy);
    for (Path artifact : artifacts.stream().sorted().distinct().toList()) {
      if (!Files.isRegularFile(artifact)) {
        continue;
      }
      boolean main =
          mainArtifact != null
              && artifact
                  .toAbsolutePath()
                  .normalize()
                  .equals(mainArtifact.toAbsolutePath().normalize());
      if (isArchive(artifact)) {
        verifyArtifact(artifact, main, catalog, diagnostics);
      } else if (isExecutableArchiveCandidate(artifact)) {
        verifyExecutableArchiveCandidate(artifact, main, catalog, diagnostics);
      } else if (isOtherContainer(artifact)) {
        diagnostics.report(
            RuleId.GB0603,
            artifact.getFileName().toString(),
            "the file is an archive or compressed file GlassBox cannot read ("
                + READABLE_ARCHIVES
                + "); it was not checked for opened classes");
      }
    }
    return diagnostics.all().stream().sorted(Diagnostic.ORDER).toList();
  }

  /**
   * Tells whether a directory is one {@link LibraryTransformer} wrote: {@code opened/} or {@code
   * original/} next to its twin, both given. The opened classes of a library are not the project's
   * own: the archive may hold another version of the same library class, which only the opened copy
   * itself (its bytes or its marker) identifies as a leak.
   */
  private static boolean isLibraryDirectory(
      Path dir, String name, List<Path> originalDirs, List<Path> openedDirs) {
    if (dir.getFileName() == null || !dir.getFileName().toString().equals(name)) {
      return false;
    }
    boolean original = name.equals(LibraryTransformer.ORIGINAL_DIRECTORY);
    Path twin =
        dir.resolveSibling(
            original ? LibraryTransformer.OPENED_DIRECTORY : LibraryTransformer.ORIGINAL_DIRECTORY);
    return (original ? openedDirs : originalDirs).contains(twin);
  }

  /** The original and opened classes, indexed for the lookups {@link #checkClassEntry} needs. */
  private record Catalog(
      Map<String, byte[]> originals,
      Map<String, byte[]> opened,
      Map<String, String> openedByHash,
      Map<String, List<String>> openedByIdentity,
      Map<String, List<String>> originalsByIdentity,
      Map<String, String> codeShapes,
      Set<String> libraryClasses,
      boolean exactCopiesOnly) {

    /**
     * The original classes by relocation identity, built on first use: only the main artifact needs
     * it, and only for a class that is not at its own path.
     */
    Map<String, List<String>> originalIdentities() {
      if (originalsByIdentity.isEmpty() && !originals.isEmpty()) {
        originals.forEach((name, bytes) -> {
          if (!libraryClasses.contains(name)) {
            originalsByIdentity
                .computeIfAbsent(
                    AccessSummary.of(bytes).relocationIdentity(), k -> new ArrayList<>())
                .add(name);
          }
        });
      }
      return originalsByIdentity;
    }

    /**
     * The original classes a class is a relocated copy of: those of the same identity whose code is
     * the same too. Every one is kept; two project classes can be alike in everything but access.
     */
    List<String> relocatedFrom(@Nullable List<String> sameIdentity, byte[] bytes) {
      if (sameIdentity == null) {
        return List.of();
      }
      String shape = AccessSummary.codeShape(bytes);
      return sameIdentity.stream()
          .filter(name -> originals.containsKey(name))
          .filter(name ->
              codeShapes
                  .computeIfAbsent(name, n -> AccessSummary.codeShape(originals.get(n)))
                  .equals(shape))
          .toList();
    }

    static Catalog of(
        Map<String, byte[]> originals,
        Map<String, byte[]> opened,
        Set<String> libraryClasses,
        boolean exactCopiesOnly) {
      Map<String, String> byHash = new HashMap<>();
      Map<String, List<String>> byIdentity = new HashMap<>();
      opened.forEach((name, bytes) -> {
        byHash.put(sha256(bytes), name);
        if (libraryClasses.contains(name)) {
          return;
        }
        byIdentity
            .computeIfAbsent(AccessSummary.of(bytes).relocationIdentity(), k -> new ArrayList<>())
            .add(name);
      });
      return new Catalog(
          originals,
          opened,
          byHash,
          byIdentity,
          new HashMap<>(),
          new HashMap<>(),
          libraryClasses,
          exactCopiesOnly);
    }
  }

  private static void verifyArtifact(
      Path artifact, boolean main, Catalog catalog, Diagnostics diagnostics) {
    try (ZipFile zip = new ZipFile(artifact.toFile())) {
      scanEntries(zip, artifact.getFileName().toString(), main, catalog, diagnostics);
    } catch (IOException e) {
      throw new UncheckedIOException(
          "Cannot read the artifact " + artifact + ": " + reasonOf(e), e);
    }
  }

  /**
   * Why an I/O operation failed, for a message that already names the file: the reason of a {@link
   * FileSystemException}, whose message repeats the path, or else the message, and the exception's
   * name if there is none.
   *
   * @param e the failure
   * @return the reason, never {@code null}
   */
  static String reasonOf(IOException e) {
    String reason = e instanceof FileSystemException f ? f.getReason() : e.getMessage();
    return reason != null ? reason : e.getClass().getSimpleName();
  }

  /**
   * Tells whether a file that does not start with a zip signature might still be one: a fully
   * executable jar, war or ear with a launch script prepended before the zip data (Spring Boot's
   * {@code launchScript()}, or any other shell wrapper). {@link ZipFile} reads such a file
   * correctly regardless of what precedes the zip data, since it locates the central directory from
   * the end of the file; only the signature check {@link #isArchive} does at the very start misses
   * it.
   */
  static boolean isExecutableArchiveCandidate(Path file) {
    if (hasArchiveName(file)) {
      return true;
    }
    try (InputStream in = Files.newInputStream(file)) {
      byte[] header = in.readNBytes(2);
      return header.length == 2 && header[0] == '#' && header[1] == '!';
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + file, e);
    }
  }

  /**
   * Whether a file is named like a zip-based archive that does not start with a zip signature: a
   * {@code .jmod} starts with the four bytes {@code JM 1 0} before its zip data, and any of them
   * may have a launch script before it.
   */
  private static boolean hasArchiveName(Path file) {
    String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
    return name.endsWith(".jar")
        || name.endsWith(".war")
        || name.endsWith(".ear")
        || name.endsWith(".rar")
        || name.endsWith(".jmod");
  }

  /**
   * Verifies a file that only looked like an executable archive by its name or a shebang, never
   * confirmed by {@link #isArchive}: unlike {@link #verifyArtifact}, a file that turns out not to
   * even open as a zip is reported as not checked ({@link RuleId#GB0603}) rather than failing the
   * whole verification, since the name or the shebang was only ever a hint. Once it opens, a
   * failure while scanning its entries (corrupt entry data) fails the build the same way {@link
   * #verifyArtifact} does, instead of being downgraded to the same "not checked" diagnostic after
   * only a partial scan.
   */
  private static void verifyExecutableArchiveCandidate(
      Path artifact, boolean main, Catalog catalog, Diagnostics diagnostics) {
    ZipFile zip;
    try {
      zip = new ZipFile(artifact.toFile());
    } catch (IOException e) {
      diagnostics.report(
          RuleId.GB0603,
          artifact.getFileName().toString(),
          hasArchiveName(artifact)
              ? "the file is an archive GlassBox cannot read as a zip ("
                  + READABLE_ARCHIVES
                  + "); it was not checked for opened classes"
              : "the file is a script (it starts with #!) with no zip archive behind it; it was"
                  + " not checked for opened classes");
      return;
    }
    try (ZipFile opened = zip) {
      scanEntries(opened, artifact.getFileName().toString(), main, catalog, diagnostics);
    } catch (IOException e) {
      throw new UncheckedIOException(
          "Cannot read the artifact " + artifact + ": " + reasonOf(e), e);
    }
  }

  private static void scanEntries(
      ZipFile zip, String artifactName, boolean main, Catalog catalog, Diagnostics diagnostics)
      throws IOException {
    Set<String> archiveClasses = classPaths(zip);
    Enumeration<? extends ZipEntry> entries = zip.entries();
    while (entries.hasMoreElements()) {
      ZipEntry entry = entries.nextElement();
      if (entry.isDirectory()) {
        continue;
      }
      String entryName = entry.getName();
      String location = artifactName + "!/" + entryName;
      if (isNestedArchiveName(entryName)) {
        byte[] bytes;
        try (InputStream in = zip.getInputStream(entry)) {
          bytes = in.readAllBytes();
        }
        verifyNestedArchive(bytes, location, catalog, diagnostics, 1, archiveClasses);
      } else if (entryName.endsWith(".class")) {
        byte[] bytes;
        try (InputStream in = zip.getInputStream(entry)) {
          bytes = in.readAllBytes();
        }
        checkClassEntry(
            location,
            classPath(entryName),
            bytes,
            main,
            archiveClasses,
            Set.of(),
            catalog,
            diagnostics);
      }
    }
  }

  /**
   * Reads one nested archive through its central directory, the way {@link ZipFile} does, so a
   * fully executable jar (a launch script prepended before the zip data, as Spring Boot writes) is
   * still read correctly; a sequential reader such as {@link ZipInputStream} expects the first
   * local file header at offset 0 and silently sees an empty archive instead. An entry that is not
   * valid zip data at all, or a file merely named {@code .jar}, is reported as not checked ({@link
   * RuleId#GB0603}) at its own location, so one bad entry does not abort the check of the rest of
   * the artifact; nesting deeper than {@link #MAX_NESTING_DEPTH} is reported the same way instead
   * of silently stopping.
   */
  private static void verifyNestedArchive(
      byte[] bytes,
      String location,
      Catalog catalog,
      Diagnostics diagnostics,
      int depth,
      Set<String> ancestorClasses) {
    if (depth > MAX_NESTING_DEPTH) {
      diagnostics.report(
          RuleId.GB0603,
          location,
          "the archive is nested more than "
              + MAX_NESTING_DEPTH
              + " levels deep; it was not checked for opened classes");
      return;
    }
    Path temp;
    try {
      temp = Files.createTempFile("glassbox-nested-", ".zip");
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot create a temporary file to read " + location, e);
    }
    // The write is inside the try that deletes the file, so a failed write (a full disk) does not
    // leave it behind.
    try {
      try {
        Files.write(temp, bytes);
      } catch (IOException e) {
        throw new UncheckedIOException("Cannot write a temporary file to read " + location, e);
      }
      try (ZipFile zip = new ZipFile(temp.toFile())) {
        // The classes the archive sees: its own and those of the archives around it, so a Spring
        // Boot or WAR dependency is told apart from a project class in BOOT-INF/classes.
        Set<String> archiveClasses = classPaths(zip);
        Set<String> aroundClasses = new HashSet<>(ancestorClasses);
        aroundClasses.addAll(archiveClasses);
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
          ZipEntry entry = entries.nextElement();
          if (entry.isDirectory()) {
            continue;
          }
          String entryName = entry.getName();
          String entryLocation = location + "!/" + entryName;
          byte[] entryBytes;
          try (InputStream in = zip.getInputStream(entry)) {
            entryBytes = in.readAllBytes();
          }
          if (isNestedArchiveName(entryName)) {
            verifyNestedArchive(
                entryBytes, entryLocation, catalog, diagnostics, depth + 1, aroundClasses);
          } else if (entryName.endsWith(".class")) {
            checkClassEntry(
                entryLocation,
                classPath(entryName),
                entryBytes,
                false,
                archiveClasses,
                ancestorClasses,
                catalog,
                diagnostics);
          }
        }
      } catch (IOException e) {
        diagnostics.report(
            RuleId.GB0603,
            location,
            "the nested archive cannot be read ("
                + e.getMessage()
                + "); it was not checked for"
                + " opened classes");
      }
    } finally {
      try {
        Files.deleteIfExists(temp);
      } catch (IOException e) {
        // Best effort: a stale temp file does not affect the result, and the OS cleans it up.
      }
    }
  }

  /** The class paths of an archive, without the {@code BOOT-INF/classes/} style roots. */
  private static Set<String> classPaths(ZipFile zip) {
    return zip.stream()
        .filter(entry -> !entry.isDirectory() && entry.getName().endsWith(".class"))
        .map(entry -> classPath(entry.getName()))
        .collect(Collectors.toSet());
  }

  /**
   * Checks one class entry. A class file ASM cannot read (malformed, or compiled for a newer JDK
   * than the bundled ASM supports) is reported as not checked ({@link RuleId#GB0603}); the other
   * entries are still checked.
   */
  private static void checkClassEntry(
      String location,
      String entryPath,
      byte[] bytes,
      boolean main,
      Set<String> archiveClasses,
      Set<String> ancestorClasses,
      Catalog catalog,
      Diagnostics diagnostics) {
    try {
      inspectClassEntry(
          location, entryPath, bytes, main, archiveClasses, ancestorClasses, catalog, diagnostics);
    } catch (RuntimeException e) {
      // ASM throws more than IllegalArgumentException and IndexOutOfBoundsException on a damaged
      // class: a negative array size, a null attribute. None of it may fail the whole check.
      diagnostics.report(
          RuleId.GB0603,
          location,
          "the class file cannot be read ("
              + e.getMessage()
              + "); it was not checked for opened classes");
    }
  }

  private static void inspectClassEntry(
      String location,
      String entryPath,
      byte[] bytes,
      boolean main,
      Set<String> archiveClasses,
      Set<String> ancestorClasses,
      Catalog catalog,
      Diagnostics diagnostics) {
    String openedMatch = catalog.openedByHash().get(sha256(bytes));
    AccessSummary marked = markedSummary(bytes);
    // A multi-release compiler output has its own META-INF/versions/<N>/ classes; only an entry the
    // compiler output does not have at its exact path is compared with the base class.
    boolean exact = catalog.originals().containsKey(entryPath);
    String name = exact ? entryPath : MULTI_RELEASE_PREFIX.matcher(entryPath).replaceFirst("");
    byte[] original = catalog.originals().get(name);
    if (openedMatch != null) {
      diagnostics.report(
          RuleId.GB0601,
          location,
          "the artifact contains the GlassBox-opened version of "
              + openedMatch
              + "; opened classes must only be used by tests");
    } else if (marked != null) {
      diagnostics.report(
          RuleId.GB0601,
          location,
          describeOpenedCopy(entryPath, bytes, marked, catalog, archiveClasses, ancestorClasses));
    } else if (catalog.exactCopiesOnly()) {
      return;
    } else if (catalog.libraryClasses().contains(name)) {
      // Its bytes and marker were checked above. What is left is the library class at another
      // version, or GlassBox's copy that a tool changed.
      checkLibraryClass(location, name, bytes, original, diagnostics);
    } else if (original != null) {
      if (catalog.opened().containsKey(name)
          && !Arrays.equals(original, bytes)
          && grantsMoreAccess(bytes, original)) {
        diagnostics.report(
            RuleId.GB0601,
            location,
            "the artifact contains " + name + " with access flags wider than the compiler output");
      } else if (main
          && exact
          && !isModuleDescriptor(name)
          && !Arrays.equals(original, bytes)
          && grantsMoreAccess(bytes, original)) {
        diagnostics.report(RuleId.GB0601, location, MAIN_ARTIFACT_WIDENED + name);
      }
    } else {
      AccessSummary summary = AccessSummary.of(bytes);
      String identity = summary.relocationIdentity();
      List<String> relocatedFrom =
          catalog.relocatedFrom(catalog.openedByIdentity().get(identity), bytes);
      boolean relocatedOpened = !relocatedFrom.isEmpty();
      if (!relocatedOpened && main) {
        relocatedFrom = catalog.relocatedFrom(catalog.originalIdentities().get(identity), bytes);
      }
      // A class whose original is in the same archive, or in one around it, at its own path is that
      // original's neighbour, not a relocated copy of it: a dependency class can have the same
      // shape. A copy that carries the marker never gets here.
      if (relocatedFrom.stream()
          .anyMatch(from -> archiveClasses.contains(from) || ancestorClasses.contains(from))) {
        return;
      }
      // Wider only if no original of its shape explains its access: a copy of the one it matches
      // exactly is no widened copy of another one.
      if (!relocatedFrom.isEmpty()
          && relocatedFrom.stream()
              .allMatch(from ->
                  summary.widensRelocated(AccessSummary.of(catalog.originals().get(from))))) {
        diagnostics.report(
            RuleId.GB0601,
            location,
            relocatedOpened
                ? "the artifact contains "
                    + relocatedFrom.get(0)
                    + " with access flags wider than the compiler output"
                : MAIN_ARTIFACT_WIDENED + relocatedFrom.get(0));
      }
    }
  }

  /**
   * Checks a library class of the archive that is no exact copy and has no marker. If it is the
   * opened copy but for access (the marker removed, debug information stripped) it is a leak. If it
   * is a different class file with wider access than the test version, it is another version of the
   * library, or an opened copy a tool rewrote: only a warning, the two cannot be told apart.
   */
  private static void checkLibraryClass(
      String location,
      String name,
      byte[] bytes,
      @Nullable byte[] original,
      Diagnostics diagnostics) {
    byte[] test = Objects.requireNonNull(original);
    if (Arrays.equals(test, bytes) || !grantsMoreAccess(bytes, test)) {
      return;
    }
    if (ClassStructure.sameButForOpening(bytes, test)) {
      diagnostics.report(
          RuleId.GB0601,
          location,
          "the artifact contains "
              + name
              + " as GlassBox opened it, without its "
              + OpenedMarker.SIMPLE_NAME
              + " marker; opened classes must only be used by tests");
    } else {
      diagnostics.report(
          RuleId.GB0604,
          location,
          "the archive packs a different version of "
              + name.substring(0, name.length() - ".class".length()).replace('/', '.')
              + " than the tests use (wider access than the test version); if a post-processor"
              + " rewrote a GlassBox opened copy, this could also be a leak");
    }
  }

  /**
   * The summary of a class that carries the {@link OpenedMarker}, or {@code null}. A class that
   * does not mention the marker's name at all is not parsed.
   */
  private static @Nullable AccessSummary markedSummary(byte[] bytes) {
    if (!contains(bytes, MARKER_NAME)) {
      return null;
    }
    AccessSummary summary = AccessSummary.of(bytes);
    return summary.isMarkedOpened() ? summary : null;
  }

  private static boolean contains(byte[] bytes, byte[] needle) {
    outer:
    for (int i = 0; i <= bytes.length - needle.length; i++) {
      for (int j = 0; j < needle.length; j++) {
        if (bytes[i + j] != needle[j]) {
          continue outer;
        }
      }
      return true;
    }
    return false;
  }

  /**
   * Explains an opened copy. The original is named when it is in the archive or around it, found by
   * the class's own name or, for a relocated copy, by its shape.
   */
  private static String describeOpenedCopy(
      String entryPath,
      byte[] bytes,
      AccessSummary summary,
      Catalog catalog,
      Set<String> archiveClasses,
      Set<String> ancestorClasses) {
    String own = summary.internalName() + ".class";
    String original = catalog.originals().containsKey(own) ? own : null;
    if (original == null) {
      String identity = summary.relocationIdentity();
      List<String> candidates =
          catalog.relocatedFrom(catalog.openedByIdentity().get(identity), bytes);
      if (candidates.isEmpty()) {
        candidates = catalog.relocatedFrom(catalog.originalIdentities().get(identity), bytes);
      }
      original = candidates.isEmpty() ? null : candidates.get(0);
    }
    // The entry's own path is not "another" class: a copy at the original's path replaced it.
    if (original != null
        && ((archiveClasses.contains(original) && !original.equals(entryPath))
            || ancestorClasses.contains(original))) {
      return entryPath
          + " is an opened copy of "
          + original
          + "; opened classes must only be used by tests";
    }
    return entryPath
        + " carries the "
        + OpenedMarker.SIMPLE_NAME
        + " marker: GlassBox opened it; opened classes must only be used by tests";
  }

  /**
   * Tells whether a class at the path of its original grants more access than the original. A
   * relocating shade rewrites the types in the member descriptors too ({@code
   * apply(Lorg/dep/Dep;)V} becomes {@code apply(Lshaded/Dep;)V}), so the members are also compared
   * without package names.
   */
  private static boolean grantsMoreAccess(byte[] bytes, byte[] original) {
    AccessSummary summary = AccessSummary.of(bytes);
    AccessSummary before = AccessSummary.of(original);
    return summary.widens(before) || summary.widensRelocated(before);
  }

  /**
   * Tells whether a file is a zip-based archive (jar, war, ear, rar, jmod, zip). Other attached
   * files, such as the consumer POM of Maven 4, are not checked.
   *
   * @param file the file
   * @return {@code true} if the file starts with a zip local-file or end-of-directory header
   */
  public static boolean isArchive(Path file) {
    if (!Files.isRegularFile(file)) {
      return false;
    }
    try (InputStream in = Files.newInputStream(file)) {
      byte[] header = in.readNBytes(4);
      return header.length == 4
          && header[0] == 'P'
          && header[1] == 'K'
          && ((header[2] == 3 && header[3] == 4) || (header[2] == 5 && header[3] == 6));
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + file, e);
    }
  }

  /**
   * Tells whether a file that is no zip archive is another container that could hold classes: gzip,
   * bzip2, xz, zstd, 7z, tar, rpm or ar (deb). Text files such as the consumer POM, signatures or
   * SBOMs cannot, and are not reported.
   */
  private static boolean isOtherContainer(Path file) {
    byte[] header;
    try (InputStream in = Files.newInputStream(file)) {
      header = in.readNBytes(265);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + file, e);
    }
    return startsWith(header, 0x1F, 0x8B)
        || startsWith(header, 'B', 'Z', 'h')
        || startsWith(header, 0xFD, '7', 'z', 'X', 'Z', 0x00)
        || startsWith(header, 0x28, 0xB5, 0x2F, 0xFD)
        || startsWith(header, '7', 'z', 0xBC, 0xAF, 0x27, 0x1C)
        || startsWith(header, 0xED, 0xAB, 0xEE, 0xDB)
        || startsWith(header, '!', '<', 'a', 'r', 'c', 'h', '>')
        || (header.length >= 262
            && new String(header, 257, 5, StandardCharsets.US_ASCII).equals("ustar"));
  }

  private static boolean startsWith(byte[] header, int... magic) {
    if (header.length < magic.length) {
      return false;
    }
    for (int i = 0; i < magic.length; i++) {
      if ((header[i] & 0xFF) != magic[i]) {
        return false;
      }
    }
    return true;
  }

  static boolean isNestedArchiveName(String entryName) {
    String lower = entryName.toLowerCase(Locale.ROOT);
    return NESTED_ARCHIVE_SUFFIXES.stream().anyMatch(lower::endsWith);
  }

  private static String sha256(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new AssertionError("SHA-256 is a mandatory JDK algorithm", e);
    }
  }

  /**
   * Module descriptors are excluded from the widening check of the main artifact. Packaging tools
   * rewrite them (for example {@code maven-jar-plugin} adds the {@code ModulePackages} attribute),
   * and the test copy's descriptor differs from the compiler output as well: {@code
   * ModuleExports.export} adds exports for the opened packages, so a descriptor comparison could
   * not tell a packaging change from the test copy.
   */
  private static boolean isModuleDescriptor(String classPath) {
    return classPath.equals("module-info.class") || classPath.endsWith("/module-info.class");
  }

  private static String classPath(String entryName) {
    String name = entryName;
    for (String root : CLASS_ROOTS) {
      if (name.startsWith(root)) {
        name = name.substring(root.length());
        break;
      }
    }
    return name;
  }

  private static Map<String, byte[]> classes(Path dir) {
    Map<String, byte[]> result = new TreeMap<>();
    if (!Files.isDirectory(dir)) {
      return result;
    }
    try (Stream<Path> stream = Files.walk(dir)) {
      for (Path file : stream.filter(Files::isRegularFile).toList()) {
        String relative = dir.relativize(file).toString().replace('\\', '/');
        if (relative.endsWith(".class")) {
          result.put(relative, Files.readAllBytes(file));
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + dir, e);
    }
    return result;
  }
}
