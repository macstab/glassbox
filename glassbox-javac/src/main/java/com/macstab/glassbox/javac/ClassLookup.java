/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Elements;

import org.jspecify.annotations.Nullable;

/**
 * Tells whether a class exists on a classpath, in the JDK or in the scanned sources.
 *
 * <p>Jar contents are listed once; directories are checked per lookup. JDK classes are resolved by
 * the javac of the scan ({@link Elements}), never through the class loaders of the build tool: its
 * own classes are not on the classpath of the tests.
 */
final class ClassLookup {

  private final List<Path> directories;
  private final Elements elements;
  private final Set<String> jarClasses = new HashSet<>();
  private final Set<String> sourceTypes = new HashSet<>();

  ClassLookup(List<Path> classpath, Elements elements) {
    this.elements = elements;
    this.directories = classpath.stream().filter(Files::isDirectory).toList();
    for (Path entry : classpath) {
      if (Files.isRegularFile(entry)) {
        list(entry);
      }
    }
  }

  void addSourceTypes(Collection<String> binaryNames) {
    sourceTypes.addAll(binaryNames);
  }

  boolean isSourceType(String binaryName) {
    return sourceTypes.contains(binaryName);
  }

  /** Tells whether a class with this binary name exists. */
  boolean exists(String binaryName) {
    if (sourceTypes.contains(binaryName)) {
      return true;
    }
    String resource = binaryName.replace('.', '/') + ".class";
    if (jarClasses.contains(resource)) {
      return true;
    }
    for (Path directory : directories) {
      if (Files.isRegularFile(directory.resolve(resource))) {
        return true;
      }
    }
    TypeElement type = elements.getTypeElement(binaryName.replace('$', '.'));
    // The canonical name of a member type also finds it; only its binary name is its class.
    return type != null && elements.getBinaryName(type).contentEquals(binaryName);
  }

  /**
   * Converts a qualified source name such as {@code com.acme.Outer.Inner} to the binary name of an
   * existing class, {@code com.acme.Outer$Inner}; the longest package wins.
   *
   * @return the binary name, or {@code null} if no such class exists
   */
  @Nullable String binaryName(String qualifiedName) {
    String[] parts = qualifiedName.split("\\.");
    for (int packageParts = parts.length - 1; packageParts >= 0; packageParts--) {
      StringBuilder name = new StringBuilder();
      for (int i = 0; i < parts.length; i++) {
        if (i > 0) {
          name.append(i < packageParts + 1 ? '.' : '$');
        }
        name.append(parts[i]);
      }
      if (exists(name.toString())) {
        return name.toString();
      }
    }
    return null;
  }

  /** Lists the classes of an archive; like javac, it skips a file that is no archive. */
  private void list(Path jar) {
    try (ZipFile zip = new ZipFile(jar.toFile())) {
      zip.stream()
          .map(ZipEntry::getName)
          .filter(name -> name.endsWith(".class") && !name.startsWith("META-INF/"))
          .forEach(jarClasses::add);
    } catch (ZipException e) {
      // A native library or another resource on the classpath: no classes.
    } catch (IOException e) {
      throw new UncheckedIOException("GlassBox: cannot read " + jar, e);
    }
  }
}
