/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.RuleId;

/**
 * All classes of the transformed output plus lazy lookup of supertypes on the classpath and in the
 * running JDK.
 *
 * <p>Only classes of the output are analyzed for conflicts; external classes are read to resolve
 * the hierarchy, for example default methods of a JDK interface.
 */
public final class ClassIndex {

  private final Map<String, ClassInfo> classes;
  private final List<Path> classpath;
  private final Map<String, Optional<ClassInfo>> external;
  private final Map<Path, Set<String>> jarEntryNames;
  private final Map<String, List<String>> directSubclasses = new HashMap<>();
  private final Map<String, String> unreadable = new LinkedHashMap<>();

  /**
   * Creates an index.
   *
   * @param classes the classes of the output, by internal name
   * @param classpath additional directories and jars used to resolve supertypes
   */
  public ClassIndex(Map<String, ClassInfo> classes, List<Path> classpath) {
    this(classes, classpath, new HashMap<>(), new HashMap<>());
  }

  /**
   * Creates an index that shares its classpath caches with other indexes of the same
   * transformation, so a jar on the classpath is listed and read only once even when several
   * indexes are built for it (for example one per library entry).
   *
   * @param classes the classes of the output, by internal name
   * @param classpath additional directories and jars used to resolve supertypes
   * @param external shared cache of classes resolved outside the output, by internal name
   * @param jarEntryNames shared cache of jar entry names, by classpath entry
   */
  public ClassIndex(
      Map<String, ClassInfo> classes,
      List<Path> classpath,
      Map<String, Optional<ClassInfo>> external,
      Map<Path, Set<String>> jarEntryNames) {
    this.classes = new TreeMap<>(classes);
    this.classpath = List.copyOf(classpath);
    this.external = external;
    this.jarEntryNames = jarEntryNames;
    for (ClassInfo info : this.classes.values()) {
      if (info.superName() != null) {
        directSubclasses.computeIfAbsent(info.superName(), k -> new ArrayList<>()).add(info.name());
      }
    }
  }

  /**
   * Returns the classes of the output in name order.
   *
   * @return the classes
   */
  public Collection<ClassInfo> classes() {
    return classes.values();
  }

  /**
   * Finds a class of the output.
   *
   * @param name the internal name
   * @return the class, or empty if it is not part of the output
   */
  public Optional<ClassInfo> local(String name) {
    return Optional.ofNullable(classes.get(name));
  }

  /**
   * Finds a class in the output, on the classpath or in the running JDK.
   *
   * @param name the internal name
   * @return the class, or empty if it cannot be found
   */
  public Optional<ClassInfo> resolve(String name) {
    ClassInfo local = classes.get(name);
    if (local != null) {
      return Optional.of(local);
    }
    return external.computeIfAbsent(name, this::loadExternal);
  }

  /**
   * Returns all subclasses of a class within the output, transitively, in name order.
   *
   * @param name the internal name
   * @return the subclasses
   */
  public List<ClassInfo> subclassesOf(String name) {
    Set<String> seen = new LinkedHashSet<>();
    Deque<String> queue = new ArrayDeque<>(directSubclasses.getOrDefault(name, List.of()));
    while (!queue.isEmpty()) {
      String next = queue.removeFirst();
      if (seen.add(next)) {
        queue.addAll(directSubclasses.getOrDefault(next, List.of()));
      }
    }
    return seen.stream().sorted().map(classes::get).toList();
  }

  /**
   * Tells whether a class is the given class or one of its subclasses within the output.
   *
   * @param candidate the internal name to test
   * @param root the root class
   * @return {@code true} if {@code candidate} is {@code root} or extends it
   */
  public boolean isSameOrSubclass(String candidate, String root) {
    String current = candidate;
    Set<String> seen = new LinkedHashSet<>();
    while (current != null && seen.add(current)) {
      if (current.equals(root)) {
        return true;
      }
      current = resolve(current).map(ClassInfo::superName).orElse(null);
    }
    return false;
  }

  /**
   * Returns all interfaces a class implements, directly or through superclasses and
   * superinterfaces, in a stable order.
   *
   * @param name the internal name of the class
   * @return the interfaces that could be resolved
   */
  public List<ClassInfo> allInterfaces(String name) {
    Set<String> seen = new LinkedHashSet<>();
    Deque<String> queue = new ArrayDeque<>();
    String current = name;
    Set<String> visitedClasses = new LinkedHashSet<>();
    while (current != null && visitedClasses.add(current)) {
      Optional<ClassInfo> info = resolve(current);
      if (info.isEmpty()) {
        break;
      }
      queue.addAll(info.get().interfaces());
      current = info.get().superName();
    }
    List<ClassInfo> result = new ArrayList<>();
    while (!queue.isEmpty()) {
      String next = queue.removeFirst();
      if (seen.add(next)) {
        resolve(next)
            .ifPresent(info -> {
              result.add(info);
              queue.addAll(info.interfaces());
            });
      }
    }
    return result;
  }

  private Optional<ClassInfo> loadExternal(String name) {
    String resource = name + ".class";
    for (Path entry : classpath) {
      Optional<byte[]> bytes = read(entry, resource);
      if (bytes.isPresent()) {
        return scanExternal(name, bytes.get());
      }
    }
    // JDK supertypes come from the JDK that runs the build, read through the platform class loader:
    // it reaches the JDK modules without the build tool's own class path. The target release of
    // the compilation is not consulted. Only the superclass chain and the interfaces of an opened
    // class are read from here, and a JDK class does not change its supertypes between releases in
    // a way that decides whether a method overrides another.
    try (InputStream in = ClassLoader.getPlatformClassLoader().getResourceAsStream(resource)) {
      if (in != null) {
        return scanExternal(name, in.readAllBytes());
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + resource + " from the JDK", e);
    }
    return Optional.empty();
  }

  /**
   * Scans an external class. One ASM cannot read, such as a JDK class newer than the bundled ASM
   * supports, is unresolved like a class that was not found, and is recorded for {@link
   * #unreadable()}.
   */
  private Optional<ClassInfo> scanExternal(String name, byte[] bytes) {
    try {
      return Optional.of(ClassScanner.scan(bytes, false));
    } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
      unreadable.put(name, e.getMessage());
      return Optional.empty();
    }
  }

  /**
   * The external classes this index could not read and treated as unresolved, by internal name,
   * with the reason.
   *
   * @return the classes in the order they were met
   */
  public Map<String, String> unreadable() {
    return Collections.unmodifiableMap(unreadable);
  }

  /**
   * Reports the unreadable classes of one or more indexes as a single warning ({@link
   * RuleId#GB0306}) that names the first class and counts the others; reports nothing if there are
   * none.
   *
   * @param unreadable the classes and reasons, as {@link #unreadable()} returns them
   * @param diagnostics where to report
   */
  public static void reportUnreadable(Map<String, String> unreadable, Diagnostics diagnostics) {
    if (unreadable.isEmpty()) {
      return;
    }
    Map.Entry<String, String> first = unreadable.entrySet().iterator().next();
    int others = unreadable.size() - 1;
    diagnostics.report(
        RuleId.GB0306,
        first.getKey().replace('/', '.'),
        "cannot read the class or archive ("
            + first.getValue()
            + "); it is treated as not found, so the dispatch and framework checks may miss what"
            + " it declares"
            + (others == 0 ? "" : "; " + others + " more classes could not be read either"));
  }

  private Optional<byte[]> read(Path entry, String resource) {
    try {
      if (Files.isDirectory(entry)) {
        Path file = entry.resolve(resource);
        return Files.isRegularFile(file) ? Optional.of(Files.readAllBytes(file)) : Optional.empty();
      }
      // The entry names of a jar are listed once and cached, so a name that is not in this jar
      // never opens it again.
      if (Files.isRegularFile(entry) && jarEntryNames(entry).contains(resource)) {
        try (ZipFile zip = new ZipFile(entry.toFile())) {
          ZipEntry zipEntry = zip.getEntry(resource);
          if (zipEntry == null) {
            return Optional.empty();
          }
          try (InputStream in = zip.getInputStream(zipEntry)) {
            return Optional.of(in.readAllBytes());
          }
        }
      }
      return Optional.empty();
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + resource + " from " + entry, e);
    }
  }

  private Set<String> jarEntryNames(Path jar) {
    return jarEntryNames.computeIfAbsent(jar, path -> listEntries(path, unreadable));
  }

  /**
   * Lists the entry names of a classpath file. A file that is no archive has no class, like a
   * missing entry, and stays silent; a file named {@code .jar} or {@code .zip} that cannot be
   * opened is recorded in {@code unreadable} under its file name, so the entries it should hold are
   * not silently missing.
   *
   * @param jar the classpath file
   * @param unreadable receives the file name and reason if a jar or zip cannot be opened
   * @return the entry names, empty if the file cannot be opened as an archive
   */
  public static Set<String> listEntries(Path jar, Map<String, String> unreadable) {
    try (ZipFile zip = new ZipFile(jar.toFile())) {
      return zip.stream().map(ZipEntry::getName).collect(Collectors.toSet());
    } catch (ZipException e) {
      String name = jar.getFileName().toString();
      String lower = name.toLowerCase(Locale.ROOT);
      if (lower.endsWith(".jar") || lower.endsWith(".zip")) {
        unreadable.put(name, "cannot open the archive: " + e.getMessage());
      }
      return Set.of();
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + jar, e);
    }
  }
}
