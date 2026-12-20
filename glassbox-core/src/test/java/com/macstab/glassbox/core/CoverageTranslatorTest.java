/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.assertj.core.groups.Tuple;
import org.jacoco.core.data.ExecutionDataStore;
import org.jacoco.core.instr.Instrumenter;
import org.jacoco.core.internal.data.CRC64;
import org.jacoco.core.runtime.OfflineInstrumentationAccessGenerator;
import org.jacoco.core.tools.ExecFileLoader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import com.macstab.glassbox.core.internal.ClassId;
import com.macstab.glassbox.core.internal.ExecutionData;

/**
 * The JaCoCo execution data of tests that ran on the opened classes, translated to the original
 * class ids, is exactly the data the same run records on the original classes. Checked with the
 * real JaCoCo agent.
 */
class CoverageTranslatorTest {

  private static final Map<String, String> SOURCES =
      Map.of(
          "com/acme/Calc.java",
          """
          package com.acme;
          import com.macstab.glassbox.GlassBox;
          import java.util.HashMap;
          import java.util.Map;
          import java.util.function.IntUnaryOperator;
          public class Calc {
            @GlassBox("exercised by the test") private final Map<String, Integer> cache = new HashMap<>();
            public int price(String code, int base) {
              return cache.computeIfAbsent(code, c -> discount(base));
            }
            @GlassBox("exercised by the test") private int discount(int price) {
              try {
                return price > 10 ? price - 1 : Rate.of(price).apply(price);
              } catch (IllegalStateException e) {
                return -1;
              }
            }
            public final int untouched(int x) {
              switch (x) {
                case 1: return 10;
                case 2: return 20;
                default: return x;
              }
            }
            @GlassBox(value = "exercised by the test", constructors = true)
            private static final class Rate {
              @GlassBox("exercised by the test") private final IntUnaryOperator operator;
              private Rate(IntUnaryOperator operator) { this.operator = operator; }
              static Rate of(int price) { return new Rate(p -> p * 2); }
              int apply(int price) { return operator.applyAsInt(price); }
            }
          }
          """,
          "com/acme/Shape.java",
          """
          package com.acme;
          import com.macstab.glassbox.GlassBox;
          @GlassBox(value = "exercised by the test", unseal = true)
          public sealed interface Shape permits Circle {
            default String describe() { return "shape " + area(); }
            double area();
          }
          """,
          "com/acme/Circle.java",
          """
          package com.acme;
          public record Circle(double r) implements Shape {
            public double area() { return r > 0 ? Math.PI * r * r : 0; }
          }
          """,
          "com/acme/Main.java",
          """
          package com.acme;
          public class Main {
            public static void main(String[] args) {
              Calc calc = new Calc();
              calc.price("a", 5);
              calc.price("b", 50);
              calc.untouched(2);
              System.out.println(new Circle(1).describe());
            }
          }
          """);

  @TempDir Path dir;
  private Path original;
  private Path opened;

  @BeforeEach
  void transform() {
    original = Fixtures.compile(dir.resolve("main"), 17, SOURCES);
    opened = dir.resolve("opened");
    GlassBoxTransformer.transform(original, opened, Options.defaults());
  }

  @Test
  void classIdsAreJacocosIds() throws IOException {
    List<byte[]> classes = new ArrayList<>(Fixtures.files(original).values());
    classes.addAll(Fixtures.files(opened).values());
    byte[] java9 = classes.get(0).clone();
    java9[7] = 53;
    classes.add(java9);
    byte[] java8 = classes.get(0).clone();
    java8[7] = 52;
    classes.add(java8);
    // A major version above 255 with 53 in its low byte is no Java 9 class file.
    byte[] notJava9 = java9.clone();
    notJava9[6] = 1;
    classes.add(notJava9);

    for (byte[] bytes : classes) {
      assertThat(ClassId.of(bytes)).isEqualTo(CRC64.classId(bytes));
    }
    assertThat(ClassId.of(java9)).isEqualTo(ClassId.of(java8));
    assertThat(ClassId.of(notJava9)).isNotEqualTo(ClassId.of(java8));
  }

  @Test
  void openingKeepsEveryProbeOfEveryClass() {
    Map<String, byte[]> openedFiles = Fixtures.files(opened);
    int changed = 0;
    for (Map.Entry<String, byte[]> file : Fixtures.files(original).entrySet()) {
      byte[] openedBytes = openedFiles.get(file.getKey());
      if (!Arrays.equals(file.getValue(), openedBytes)) {
        changed++;
      }
      assertThat(probeCount(openedBytes))
          .as(file.getKey())
          .isEqualTo(probeCount(file.getValue()))
          .isPositive();
    }
    // Calc, Calc$Rate and Shape are opened.
    assertThat(changed).isEqualTo(3);
  }

  @Test
  void mapsTheOpenedIdOfEveryChangedClassToItsOriginalId() throws IOException {
    Map<Long, Long> ids = CoverageTranslator.classIds(List.of(original), List.of(opened));

    assertThat(ids)
        .containsOnly(
            entry("com/acme/Calc.class"),
            entry("com/acme/Calc$Rate.class"),
            entry("com/acme/Shape.class"));
  }

  @Test
  void translatedDataOfTheOpenedClassesEqualsTheDataOfTheOriginalClasses() throws IOException {
    Path fromOpened = run(opened, dir.resolve("opened.exec"));
    Path fromOriginal = run(original, dir.resolve("original.exec"));
    Map<Long, Long> ids = CoverageTranslator.classIds(List.of(original), List.of(opened));

    int translated = CoverageTranslator.translate(fromOpened, ids);

    assertThat(translated).isEqualTo(3);
    ExecutionDataStore expected = load(fromOriginal);
    ExecutionDataStore actual = load(fromOpened);
    assertThat(actual.getContents())
        .extracting(data -> data.getId(), data -> data.getName())
        .containsExactlyInAnyOrderElementsOf(
            expected.getContents().stream()
                .map(data -> Tuple.tuple(data.getId(), data.getName()))
                .toList());
    for (org.jacoco.core.data.ExecutionData data : expected.getContents()) {
      assertThat(actual.get(data.getId()).getProbes())
          .as(data.getName())
          .isEqualTo(data.getProbes());
    }
  }

  @Test
  void translatesEverySessionOfAnAppendedFileOnceAndThenLeavesItAlone() throws IOException {
    Path exec = dir.resolve("jacoco.exec");
    run(opened, exec);
    run(opened, exec);
    Map<Long, Long> ids = CoverageTranslator.classIds(List.of(original), List.of(opened));
    byte[] agentWritten = Files.readAllBytes(exec);

    assertThat(ExecutionData.toBytes(ExecutionData.read(Files.newInputStream(exec))))
        .as("written back unchanged")
        .isEqualTo(agentWritten);
    assertThat(CoverageTranslator.translate(exec, ids)).isEqualTo(6);
    byte[] translated = Files.readAllBytes(exec);
    assertThat(CoverageTranslator.translate(exec, ids)).isZero();
    assertThat(Files.readAllBytes(exec)).isEqualTo(translated);

    ExecFileLoader loader = new ExecFileLoader();
    loader.load(exec.toFile());
    assertThat(loader.getSessionInfoStore().getInfos()).hasSize(2);
    for (long openedId : ids.keySet()) {
      assertThat(loader.getExecutionDataStore().get(openedId)).isNull();
    }
  }

  @Test
  void aMissingFileHasNothingToTranslate() {
    assertThat(CoverageTranslator.translate(dir.resolve("none.exec"), Map.of(1L, 2L))).isZero();
  }

  /**
   * Two modules sharing one destfile (a reactor-wide {@code jacoco.exec} under Maven -T) each
   * translate only their own classes; the file lock must serialize the two read-translate-write
   * cycles so that neither module's result is lost to the other overwriting it.
   */
  @Test
  void concurrentTranslationOfTheSameFileFromTwoThreadsKeepsBothModulesTranslations()
      throws Exception {
    Path exec = dir.resolve("shared.exec");
    long openedA = 0x1111L;
    long originalA = 0x2222L;
    long openedB = 0x3333L;
    long originalB = 0x4444L;
    byte[] initial =
        ExecutionData.toBytes(
            List.of(
                new ExecutionData.Header(ExecutionData.VERSION),
                new ExecutionData.Session("s", 1, 2),
                new ExecutionData.ClassData(openedA, "com/acme/A", new boolean[] {true}),
                new ExecutionData.ClassData(openedB, "com/acme/B", new boolean[] {true})));

    for (int attempt = 0; attempt < 20; attempt++) {
      Files.write(exec, initial);
      CyclicBarrier start = new CyclicBarrier(2);
      Thread moduleA =
          new Thread(() -> {
            awaitBarrier(start);
            CoverageTranslator.translate(exec, Map.of(openedA, originalA));
          });
      Thread moduleB =
          new Thread(() -> {
            awaitBarrier(start);
            CoverageTranslator.translate(exec, Map.of(openedB, originalB));
          });
      moduleA.start();
      moduleB.start();
      moduleA.join();
      moduleB.join();

      List<Long> ids =
          ExecutionData.read(Files.newInputStream(exec)).stream()
              .filter(ExecutionData.ClassData.class::isInstance)
              .map(block -> ((ExecutionData.ClassData) block).id())
              .toList();
      assertThat(ids).as("attempt %d", attempt).containsExactlyInAnyOrder(originalA, originalB);
    }
  }

  /**
   * A second plugin realm (its own copy of {@link CoverageTranslator}, hence its own {@code LOCKS}
   * map) locking the same file through a different {@link FileChannel} must be waited for, not
   * raced into an {@link java.nio.channels.OverlappingFileLockException}: file locks are held per
   * JVM, so two channels of this JVM on the same file always overlap.
   */
  @Test
  void waitsForALockHeldByAnotherChannelInTheSameJvm() throws Exception {
    Path exec = dir.resolve("samejvm.exec");
    long openedId = 0x1111L;
    long originalId = 0x2222L;
    Files.write(
        exec,
        ExecutionData.toBytes(
            List.of(
                new ExecutionData.Header(ExecutionData.VERSION),
                new ExecutionData.Session("s", 1, 2),
                new ExecutionData.ClassData(openedId, "com/acme/A", new boolean[] {true}))));

    try (FileChannel other =
        FileChannel.open(exec, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
      FileLock otherLock = other.lock();
      Thread releaser =
          new Thread(() -> {
            try {
              Thread.sleep(300);
              otherLock.release();
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            } catch (IOException e) {
              throw new UncheckedIOException(e);
            }
          });
      releaser.start();

      long start = System.nanoTime();
      int translated = CoverageTranslator.translate(exec, Map.of(openedId, originalId));
      long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

      releaser.join();
      assertThat(translated).isEqualTo(1);
      assertThat(elapsedMillis).isGreaterThanOrEqualTo(200);
    }
  }

  /**
   * Another channel of this JVM that keeps the lock past the timeout is given up on with a message
   * saying so, instead of waiting forever.
   */
  @Test
  void aLockAnotherChannelKeepsPastTheTimeoutIsGivenUpOn() throws Exception {
    Path exec = Files.write(dir.resolve("kept.exec"), new byte[] {1});

    try (FileChannel other =
            FileChannel.open(exec, StandardOpenOption.READ, StandardOpenOption.WRITE);
        FileLock held = other.lock();
        FileChannel channel =
            FileChannel.open(exec, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
      long start = System.nanoTime();

      assertThatThrownBy(() -> CoverageTranslator.lockRetrying(channel, 100))
          .isInstanceOf(IOException.class)
          .hasMessage(
              "another class loader in this JVM still holds the lock on the file after 100 ms")
          .hasCauseInstanceOf(OverlappingFileLockException.class);
      assertThat((System.nanoTime() - start) / 1_000_000).isGreaterThanOrEqualTo(100);
      assertThat(held.isValid()).isTrue();
    }
  }

  /**
   * A thread interrupted while it waits for another channel's lock gives up with a message naming
   * the cause, keeps its interrupt flag for its caller, and leaves the file as it was.
   */
  @Test
  void aThreadInterruptedWhileWaitingForTheLockGivesUpAndKeepsItsInterruptFlag() throws Exception {
    Path exec = dir.resolve("interrupted.exec");
    byte[] content =
        ExecutionData.toBytes(
            List.of(
                new ExecutionData.Header(ExecutionData.VERSION),
                new ExecutionData.Session("s", 1, 2),
                new ExecutionData.ClassData(0x1111L, "com/acme/A", new boolean[] {true})));
    Files.write(exec, content);
    AtomicReference<Throwable> failure = new AtomicReference<>();
    AtomicBoolean flagKept = new AtomicBoolean();

    try (FileChannel other =
        FileChannel.open(exec, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
      FileLock held = other.lock();
      Thread waiter =
          new Thread(() -> {
            try {
              CoverageTranslator.translate(exec, Map.of(0x1111L, 0x2222L));
            } catch (Throwable e) {
              failure.set(e);
              flagKept.set(Thread.currentThread().isInterrupted());
            }
          });
      waiter.start();
      // The waiter sleeps between two attempts at the lock the other channel holds.
      while (waiter.isAlive() && waiter.getState() != Thread.State.TIMED_WAITING) {
        Thread.onSpinWait();
      }
      waiter.interrupt();
      waiter.join();
      held.release();
    }

    assertThat(failure.get())
        .isInstanceOf(UncheckedIOException.class)
        .hasMessageContaining("Interrupted while waiting for the file lock");
    assertThat(flagKept).isTrue();
    assertThat(Files.readAllBytes(exec)).isEqualTo(content);
  }

  @Test
  void withoutClassIdsOrWithADirectoryInsteadOfAFileNothingIsTranslated() throws IOException {
    Path exec = dir.resolve("untouched.exec");
    byte[] content =
        ExecutionData.toBytes(
            List.of(
                new ExecutionData.Header(ExecutionData.VERSION),
                new ExecutionData.ClassData(0x1111L, "com/acme/A", new boolean[] {true})));
    Files.write(exec, content);
    Path directory = Files.createDirectory(dir.resolve("dump.exec"));

    assertThat(CoverageTranslator.translate(exec, Map.of())).isZero();
    assertThat(CoverageTranslator.translate(directory, Map.of(0x1111L, 0x2222L))).isZero();
    assertThat(Files.readAllBytes(exec)).isEqualTo(content);
  }

  @Test
  void aMissingClassDirectoryMapsNothing() {
    Path missing = dir.resolve("never-compiled");

    assertThat(CoverageTranslator.classIds(List.of(missing), List.of(opened))).isEmpty();
    assertThat(CoverageTranslator.classIds(List.of(original), List.of(missing))).isEmpty();
  }

  @Test
  void anOpenedClassWithoutAnOriginalAndADirectoryNamedLikeAClassAreNotMapped() throws IOException {
    Map<Long, Long> expected = CoverageTranslator.classIds(List.of(original), List.of(opened));
    Files.copy(opened.resolve("com/acme/Main.class"), opened.resolve("com/acme/OnlyOpened.class"));
    Files.createDirectories(opened.resolve("com/acme/Folder.class"));
    Files.createDirectories(original.resolve("com/acme/Folder.class"));

    assertThat(CoverageTranslator.classIds(List.of(original), List.of(opened)))
        .isEqualTo(expected)
        .isNotEmpty();
  }

  @Test
  void anUnreadableClassDirectoryNamesItselfInTheFailure() throws IOException {
    Path locked = Files.createDirectories(dir.resolve("locked"));
    withoutPermissions(
        locked,
        () ->
            assertThatThrownBy(() -> CoverageTranslator.classIds(List.of(locked), List.of()))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessage("Cannot read " + locked));
  }

  @Test
  void anUnreadableClassFileNamesItselfInTheFailure() throws IOException {
    Path file = opened.resolve("com/acme/Main.class");
    withoutPermissions(
        file,
        () ->
            assertThatThrownBy(
                    () -> CoverageTranslator.classIds(List.of(original), List.of(opened)))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessage("Cannot read " + file));
  }

  /**
   * Runs the check with every permission of the path removed, skipping where that does not bind.
   */
  private static void withoutPermissions(Path path, Runnable check) throws IOException {
    assumeTrue(
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix"),
        "no POSIX permissions on this file system");
    Set<PosixFilePermission> before = Files.getPosixFilePermissions(path);
    Files.setPosixFilePermissions(path, Set.of());
    try {
      assumeTrue(!Files.isReadable(path), "permissions do not bind this user (root?)");
      check.run();
    } finally {
      Files.setPosixFilePermissions(path, before);
    }
  }

  /**
   * Another process sharing the same destfile (two Maven modules under {@code -T}, for example)
   * holds the file lock the whole time, in a real OS-level lock {@link
   * java.nio.channels.OverlappingFileLockException} does not even apply to.
   */
  @Test
  void waitsForALockHeldByAnotherProcess() throws Exception {
    Path exec = dir.resolve("otherprocess.exec");
    long openedId = 0x1111L;
    long originalId = 0x2222L;
    Files.write(
        exec,
        ExecutionData.toBytes(
            List.of(
                new ExecutionData.Header(ExecutionData.VERSION),
                new ExecutionData.Session("s", 1, 2),
                new ExecutionData.ClassData(openedId, "com/acme/A", new boolean[] {true}))));
    String javaExecutable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    Process process =
        new ProcessBuilder(
                javaExecutable,
                "-cp",
                System.getProperty("java.class.path"),
                LockHolderProcess.class.getName(),
                exec.toString(),
                "400")
            .redirectErrorStream(true)
            .start();
    try {
      BufferedReader output = new BufferedReader(new InputStreamReader(process.getInputStream()));
      assertThat(output.readLine()).isEqualTo("locked");

      long start = System.nanoTime();
      int translated = CoverageTranslator.translate(exec, Map.of(openedId, originalId));
      long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

      assertThat(translated).isEqualTo(1);
      assertThat(elapsedMillis).isGreaterThanOrEqualTo(300);
    } finally {
      assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
      assertThat(process.exitValue()).isZero();
    }
  }

  @Test
  void translationKeepsThePosixPermissionsOfTheFile() throws IOException {
    assumeTrue(
        dir.getFileSystem().supportedFileAttributeViews().contains("posix"),
        "POSIX permissions are not supported on this platform");
    Path exec = dir.resolve("perm.exec");
    long opened = 0x1111L;
    long original = 0x2222L;
    Files.write(
        exec,
        ExecutionData.toBytes(
            List.of(
                new ExecutionData.Header(ExecutionData.VERSION),
                new ExecutionData.Session("s", 1, 2),
                new ExecutionData.ClassData(opened, "com/acme/A", new boolean[] {true}))));
    Set<PosixFilePermission> permissions = PosixFilePermissions.fromString("rw-rw-r--");
    Files.setPosixFilePermissions(exec, permissions);
    Object inode = Files.getAttribute(exec, "unix:ino");

    assertThat(CoverageTranslator.translate(exec, Map.of(opened, original))).isEqualTo(1);

    assertThat(Files.getPosixFilePermissions(exec)).isEqualTo(permissions);
    assertThat(Files.getAttribute(exec, "unix:ino")).isEqualTo(inode);
  }

  private static void awaitBarrier(CyclicBarrier barrier) {
    try {
      barrier.await();
    } catch (InterruptedException | BrokenBarrierException e) {
      throw new AssertionError(e);
    }
  }

  @Test
  void namesTheFileItCannotTranslate() throws IOException {
    Path exec =
        Files.write(
            dir.resolve("future.exec"), new byte[] {0x01, (byte) 0xC0, (byte) 0xC0, 0x10, 0x08});

    assertThatThrownBy(() -> CoverageTranslator.translate(exec, Map.of(1L, 2L)))
        .isInstanceOf(UncheckedIOException.class)
        .hasMessage(
            "Cannot translate the JaCoCo execution data "
                + exec
                + " to the original classes: JaCoCo execution data format 0x1008; GlassBox reads"
                + " format 0x1007 (JaCoCo 0.7.5 and later) only");
    assertThat(Files.readAllBytes(exec)).hasSize(5);
  }

  @Test
  void keepsACommaInsideTheDestfileAsJacocoDoes() {
    Path basedir = Path.of("/work/shop").toAbsolutePath();

    // JaCoCo splits its options only at a comma followed by "key=", so this destfile is one path.
    assertThat(
            CoverageTranslator.destinationFiles(
                basedir,
                List.of(
                    "-javaagent:/m2/org.jacoco.agent-0.8.16-runtime.jar"
                        + "=destfile=/ci/a,b/target/jacoco.exec,append=true")))
        .containsExactly(Path.of("/ci/a,b/target/jacoco.exec").toAbsolutePath());
  }

  @Test
  void findsTheFilesOfTheJacocoAgentsOnACommandLine() {
    Path basedir = Path.of("/work/shop").toAbsolutePath();
    List<String> commandLines =
        List.of(
            "-javaagent:/m2/org.jacoco.agent-0.8.16-runtime.jar=destfile=/work/shop/target/jacoco.exec"
                + " -Xmx1g",
            "\"-javaagent:/my m2/org.jacoco.agent-0.8.16-runtime.jar=destfile=/my target/it.exec,"
                + "append=true\" @{argLine}",
            "-javaagent:lib/jacocoagent.jar=destfile=build/relative.exec,includes=com.*",
            "-javaagent:lib/jacocoagent.jar",
            "-javaagent:lib/jacocoagent.jar=output=tcpserver,port=6300",
            "-javaagent:lib/byte-buddy-agent.jar=destfile=other.exec",
            "-Dno.agent=here");

    assertThat(CoverageTranslator.destinationFiles(basedir, commandLines))
        .containsExactly(
            Path.of("/work/shop/target/jacoco.exec").toAbsolutePath(),
            Path.of("/my target/it.exec").toAbsolutePath(),
            basedir.resolve("build/relative.exec"),
            basedir.resolve("jacoco.exec"));
  }

  private Map.Entry<Long, Long> entry(String path) throws IOException {
    return Map.entry(
        ClassId.of(Files.readAllBytes(opened.resolve(path))),
        ClassId.of(Files.readAllBytes(original.resolve(path))));
  }

  /** Runs {@code com.acme.Main} with the JaCoCo agent, appending to the given file. */
  private static Path run(Path classes, Path exec) {
    String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    String agent = System.getProperty("glassbox.test.jacocoAgent");
    try {
      Process process =
          new ProcessBuilder(
                  java,
                  "-javaagent:" + agent + "=destfile=" + exec + ",append=true,includes=com.acme.*",
                  "-cp",
                  classes.toString() + File.pathSeparator + System.getProperty("java.class.path"),
                  "com.acme.Main")
              .redirectErrorStream(true)
              .start();
      String output = new String(process.getInputStream().readAllBytes());
      assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
      assertThat(process.exitValue()).as(output).isZero();
      assertThat(output).contains("shape 3.14");
      return exec;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }

  private static ExecutionDataStore load(Path exec) throws IOException {
    ExecFileLoader loader = new ExecFileLoader();
    loader.load(exec.toFile());
    return loader.getExecutionDataStore();
  }

  /**
   * The number of probes JaCoCo inserts into a class: offline instrumentation passes it to the
   * runtime in {@code $jacocoInit}, right before the call that returns the probe array.
   */
  private static int probeCount(byte[] bytes) {
    try {
      byte[] instrumented =
          new Instrumenter(new OfflineInstrumentationAccessGenerator())
              .instrument(bytes, "fixture");
      ClassNode node = new ClassNode();
      new ClassReader(instrumented).accept(node, 0);
      for (MethodNode method : node.methods) {
        if (!method.name.equals("$jacocoInit")) {
          continue;
        }
        for (AbstractInsnNode instruction : method.instructions) {
          if (instruction instanceof MethodInsnNode call && call.name.equals("getProbes")) {
            AbstractInsnNode count = call.getPrevious();
            if (count instanceof IntInsnNode push) {
              return push.operand;
            }
            if (count instanceof LdcInsnNode ldc) {
              return (Integer) ldc.cst;
            }
            return count.getOpcode() - Opcodes.ICONST_0;
          }
        }
      }
      return 0;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
