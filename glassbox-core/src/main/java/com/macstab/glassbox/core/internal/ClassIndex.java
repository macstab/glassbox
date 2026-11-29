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
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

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
  private final Map<String, Optional<ClassInfo>> external = new HashMap<>();
  private final Map<String, List<String>> directSubclasses = new HashMap<>();

  /**
   * Creates an index.
   *
   * @param classes the classes of the output, by internal name
   * @param classpath additional directories and jars used to resolve supertypes
   */
  public ClassIndex(Map<String, ClassInfo> classes, List<Path> classpath) {
    this.classes = new TreeMap<>(classes);
    this.classpath = List.copyOf(classpath);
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
        return Optional.of(ClassScanner.scan(bytes.get(), false));
      }
    }
    try (InputStream in = ClassLoader.getSystemResourceAsStream(resource)) {
      if (in != null) {
        return Optional.of(ClassScanner.scan(in.readAllBytes(), false));
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + resource + " from the JDK", e);
    }
    return Optional.empty();
  }

  private static Optional<byte[]> read(Path entry, String resource) {
    try {
      if (Files.isDirectory(entry)) {
        Path file = entry.resolve(resource);
        return Files.isRegularFile(file) ? Optional.of(Files.readAllBytes(file)) : Optional.empty();
      }
      if (Files.isRegularFile(entry)) {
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
}
