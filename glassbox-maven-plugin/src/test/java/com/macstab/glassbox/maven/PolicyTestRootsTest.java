/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.LibraryFingerprint;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.SourceFingerprint;
import com.macstab.glassbox.rules.SourceFingerprint.Fingerprint;

class PolicyTestRootsTest {

  @TempDir Path directory;

  private final MavenProject project = new MavenProject();
  private Path work;
  private Path policy;

  @BeforeEach
  void prepare() throws Exception {
    project.setFile(directory.resolve("pom.xml").toFile());
    project.getBuild().setDirectory(directory.resolve("target").toString());
    project.addTestCompileSourceRoot(directory.resolve("src/test/java").toString());
    work = Files.createDirectories(directory.resolve("target/glassbox"));
    policy = work.resolve("policy.json");
  }

  @Test
  void withoutAPolicyNothingIsWritten() throws Exception {
    assertFalse(PolicyTestRoots.refresh(project));
    assertFalse(Files.exists(policy));
  }

  @Test
  void unchangedRootsLeaveThePolicyAsItIs() throws Exception {
    byte[] written = writePolicy(List.of("src/test/java"));

    assertFalse(PolicyTestRoots.refresh(project));

    assertArrayEquals(written, Files.readAllBytes(policy));
  }

  @Test
  void aLateRootIsWrittenAndTheRecordsThatNamedThePolicyFollowIt() throws Exception {
    byte[] before = writePolicy(List.of("src/test/java"));
    Path marker = work.resolve("opened-classes.location");
    Files.writeString(marker, SourceFingerprint.write("../glassbox-classes", fingerprint(before)));
    Path libraries = Files.createDirectories(work.resolve("libraries"));
    Path record = libraries.resolve(LibraryFingerprint.FILE_NAME);
    Files.writeString(
        record, new LibraryFingerprint(fingerprint(before), List.of(), List.of("a")).write());
    project.addTestCompileSourceRoot(directory.resolve("src/it/java").toString());

    assertTrue(PolicyTestRoots.refresh(project));

    byte[] after = Files.readAllBytes(policy);
    Policy read = PolicyJson.read(new String(after, StandardCharsets.UTF_8));
    assertEquals(List.of("src/test/java", "src/it/java"), read.testSourceRoots());
    assertEquals(
        PolicyJson.write(policyWith(List.of("src/test/java", "src/it/java"))),
        new String(after, StandardCharsets.UTF_8));
    String digest = fingerprint(after).policyDigest();
    SourceFingerprint.Marker rewritten = SourceFingerprint.read(Files.readString(marker));
    assertEquals("../glassbox-classes", rewritten.location());
    assertEquals(fingerprint(after), rewritten.fingerprint());
    LibraryFingerprint library = LibraryFingerprint.read(Files.readString(record));
    assertEquals(digest, library.sources().policyDigest());
    assertEquals(List.of("a"), library.declaring());
  }

  @Test
  void recordsOfAnotherPolicyOrInAnotherFormStayStale() throws Exception {
    writePolicy(List.of());
    Path marker = work.resolve("opened-classes.location");
    String otherPolicy = SourceFingerprint.write("x", fingerprint(new byte[] {1}));
    Files.writeString(marker, otherPolicy);
    Path record =
        Files.createDirectories(work.resolve("libraries")).resolve(LibraryFingerprint.FILE_NAME);
    Files.writeString(record, "not a record");

    assertTrue(PolicyTestRoots.refresh(project));

    assertEquals(otherPolicy, Files.readString(marker));
    assertEquals("not a record", Files.readString(record));
  }

  @Test
  void aMarkerWithoutFingerprintAndARecordOfAnotherPolicyAreLeftAlone() throws Exception {
    writePolicy(List.of());
    Path marker = work.resolve("opened-classes.location");
    Files.writeString(marker, "../glassbox-classes\n");
    Path record =
        Files.createDirectories(work.resolve("libraries")).resolve(LibraryFingerprint.FILE_NAME);
    String other =
        new LibraryFingerprint(fingerprint(new byte[] {1}), List.of(), List.of()).write();
    Files.writeString(record, other);

    assertTrue(PolicyTestRoots.refresh(project));

    assertEquals("../glassbox-classes\n", Files.readString(marker));
    assertEquals(other, Files.readString(record));
  }

  private byte[] writePolicy(List<String> roots) throws Exception {
    byte[] bytes = PolicyJson.write(policyWith(roots)).getBytes(StandardCharsets.UTF_8);
    Files.write(policy, bytes);
    return bytes;
  }

  private static Policy policyWith(List<String> roots) {
    return Policy.builder().build().withTestSourceRoots(roots);
  }

  private Fingerprint fingerprint(byte[] policyBytes) {
    return SourceFingerprint.of(directory, List.of(), policyBytes);
  }
}
