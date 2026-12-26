/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UTFDataFormatException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.jacoco.core.data.ExecutionDataStore;
import org.jacoco.core.data.ExecutionDataWriter;
import org.jacoco.core.data.SessionInfo;
import org.jacoco.core.data.SessionInfoStore;
import org.jacoco.core.tools.ExecFileLoader;
import org.junit.jupiter.api.Test;

import com.macstab.glassbox.core.internal.ExecutionData.Block;
import com.macstab.glassbox.core.internal.ExecutionData.ClassData;
import com.macstab.glassbox.core.internal.ExecutionData.Header;
import com.macstab.glassbox.core.internal.ExecutionData.Session;

/** The execution data format, checked against JaCoCo's own reader and writer. */
class ExecutionDataTest {

  private static final long OPENED = 0x1111L;
  private static final long ORIGINAL = 0x2222L;

  @Test
  void readsWhatJacocoWritesAndWritesItBackByteForByte() throws IOException {
    byte[] jacoco =
        jacoco(
            dump(
                "first",
                probes(OPENED, "com/acme/Calc", true, false, true),
                probes(7, "com/acme/Big", pattern(300))),
            dump("second", probes(0x33, "com/acme/Single", true)));

    List<Block> blocks = ExecutionData.read(new ByteArrayInputStream(jacoco));

    assertThat(blocks)
        .extracting(Object::getClass)
        .containsExactly(
            Header.class,
            Session.class,
            ClassData.class,
            ClassData.class,
            Header.class,
            Session.class,
            ClassData.class);
    assertThat((ClassData) blocks.get(3))
        .satisfies(big -> {
          assertThat(big.name()).isEqualTo("com/acme/Big");
          assertThat(big.probes()).isEqualTo(pattern(300));
        });
    assertThat(((ClassData) blocks.get(6)).probes()).containsExactly(true);
    assertThat(ExecutionData.toBytes(blocks)).isEqualTo(jacoco);
  }

  @Test
  void translatesIdsAndJacocoReadsTheResult() throws IOException {
    List<Block> blocks =
        ExecutionData.read(
            new ByteArrayInputStream(
                jacoco(dump("s", probes(OPENED, "com/acme/Calc", true, false, true)))));

    byte[] translated =
        ExecutionData.toBytes(ExecutionData.translate(blocks, Map.of(OPENED, ORIGINAL)));

    ExecutionDataStore store = load(translated);
    assertThat(store.get(ORIGINAL).getName()).isEqualTo("com/acme/Calc");
    assertThat(store.get(ORIGINAL).getProbes()).containsExactly(true, false, true);
    assertThat(store.get(OPENED)).isNull();
  }

  @Test
  void mergesClassesThatEndUpWithTheSameIdWithinOneDump() throws IOException {
    List<Block> blocks =
        ExecutionData.read(
            new ByteArrayInputStream(
                jacoco(
                    dump(
                        "s",
                        probes(ORIGINAL, "com/acme/Calc", true, false, false),
                        probes(9, "com/acme/Other", true),
                        probes(OPENED, "com/acme/Calc", false, false, true)),
                    dump("t", probes(OPENED, "com/acme/Calc", false, true, false)))));

    List<Block> translated = ExecutionData.translate(blocks, Map.of(OPENED, ORIGINAL));

    // The second dump keeps its own entry: dumps (sessions) are never merged.
    assertThat(translated).hasSize(7);
    assertThat((ClassData) translated.get(2))
        .satisfies(calc -> {
          assertThat(calc.id()).isEqualTo(ORIGINAL);
          assertThat(calc.probes()).containsExactly(true, false, true);
        });
    assertThat(((ClassData) translated.get(3)).name()).isEqualTo("com/acme/Other");
    assertThat((ClassData) translated.get(6))
        .satisfies(calc -> {
          assertThat(calc.id()).isEqualTo(ORIGINAL);
          assertThat(calc.probes()).containsExactly(false, true, false);
        });
    assertThat(load(ExecutionData.toBytes(translated)).get(ORIGINAL).getProbes())
        .containsExactly(true, true, true);
  }

  @Test
  void refusesToMergeClassesWithDifferentProbes() throws IOException {
    List<Block> blocks =
        ExecutionData.read(
            new ByteArrayInputStream(
                jacoco(
                    dump(
                        "s",
                        probes(ORIGINAL, "com/acme/Calc", true, false),
                        probes(OPENED, "com/acme/Calc", true, false, true)))));

    assertThatThrownBy(() -> ExecutionData.translate(blocks, Map.of(OPENED, ORIGINAL)))
        .isInstanceOf(IOException.class)
        .hasMessage(
            "class id 0000000000002222 stands for com/acme/Calc with 2 probes and for"
                + " com/acme/Calc with 3 probes; these cannot be merged");
  }

  @Test
  void refusesToMergeDifferentClassesThatEndUpWithTheSameId() throws IOException {
    List<Block> blocks =
        ExecutionData.read(
            new ByteArrayInputStream(
                jacoco(
                    dump(
                        "s",
                        probes(ORIGINAL, "com/acme/Calc", true, false),
                        probes(OPENED, "com/acme/Other", true, false)))));

    assertThatThrownBy(() -> ExecutionData.translate(blocks, Map.of(OPENED, ORIGINAL)))
        .isInstanceOf(IOException.class)
        .hasMessage(
            "class id 0000000000002222 stands for com/acme/Calc with 2 probes and for"
                + " com/acme/Other with 2 probes; these cannot be merged");
  }

  @Test
  void aNameTooLongForTheFormatIsRefusedInsteadOfWrittenCut() {
    String name = "com/acme/" + "A".repeat(70_000);
    List<Block> blocks =
        List.of(new Header(ExecutionData.VERSION), new ClassData(OPENED, name, new boolean[1]));

    assertThatThrownBy(() -> ExecutionData.toBytes(blocks))
        .isInstanceOf(UncheckedIOException.class)
        .hasCauseInstanceOf(UTFDataFormatException.class);
  }

  @Test
  void leavesDataWithoutOpenedIdsAsItIs() throws IOException {
    List<Block> blocks =
        ExecutionData.read(
            new ByteArrayInputStream(jacoco(dump("s", probes(ORIGINAL, "com/acme/Calc", true)))));

    assertThat(ExecutionData.translate(blocks, Map.of(OPENED, ORIGINAL))).isEqualTo(blocks);
  }

  @Test
  void readsNothingFromEmptyData() throws IOException {
    assertThat(ExecutionData.read(new ByteArrayInputStream(new byte[0]))).isEmpty();
  }

  @Test
  void rejectsAnUnknownFormatVersion() {
    byte[] data = {0x01, (byte) 0xC0, (byte) 0xC0, 0x10, 0x08};

    assertThatThrownBy(() -> ExecutionData.read(new ByteArrayInputStream(data)))
        .hasMessage(
            "JaCoCo execution data format 0x1008; GlassBox reads format 0x1007 (JaCoCo 0.7.5 and"
                + " later) only");
  }

  @Test
  void rejectsAnUnknownBlockType() throws IOException {
    byte[] valid = jacoco(dump("s", probes(ORIGINAL, "com/acme/Calc", true)));
    byte[] data = Arrays.copyOf(valid, valid.length + 1);
    data[valid.length] = 0x12;

    assertThatThrownBy(() -> ExecutionData.read(new ByteArrayInputStream(data)))
        .hasMessage(
            "unknown block type 0x12 at block 4; GlassBox reads the JaCoCo execution data format"
                + " 0x1007 only");
  }

  @Test
  void rejectsDataThatIsNotExecutionData() {
    assertThatThrownBy(() -> ExecutionData.read(new ByteArrayInputStream(new byte[] {0x11, 0})))
        .hasMessage("not JaCoCo execution data: it starts with 0x11 instead of a header block");
    assertThatThrownBy(
            () -> ExecutionData.read(new ByteArrayInputStream(new byte[] {0x01, 0x12, 0x34})))
        .hasMessage("not JaCoCo execution data: magic number 0x1234 instead of 0xC0C0");
  }

  @Test
  void rejectsTruncatedData() throws IOException {
    byte[] valid = jacoco(dump("s", probes(ORIGINAL, "com/acme/Calc", true)));

    assertThatThrownBy(() ->
            ExecutionData.read(new ByteArrayInputStream(Arrays.copyOf(valid, valid.length - 3))))
        .hasMessage("the data ends in the middle of block 3; was it still being written?");
  }

  @Test
  void rejectsAProbeCountThatDoesNotFitIntoThirtyTwoBits() throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    java.io.DataOutputStream data = new java.io.DataOutputStream(out);
    data.writeByte(0x01); // header
    data.writeChar(0xC0C0);
    data.writeChar(0x1007);
    data.writeByte(0x11); // class: id, name, then a variable-length probe count that never ends
    data.writeLong(OPENED);
    data.writeUTF("com/acme/Calc");
    for (int i = 0; i < 5; i++) {
      data.writeByte(0x80);
    }
    data.flush();

    assertThatThrownBy(() -> ExecutionData.read(new ByteArrayInputStream(out.toByteArray())))
        .isInstanceOf(IOException.class)
        .hasMessage("probe count does not fit into 32 bits");
  }

  @Test
  void rejectsANegativeProbeCountAsAnIoExceptionNotANegativeArraySize() throws IOException {
    // FF FF FF FF 0F: five bytes that decode to -1 in 32 bits.
    byte[] data = classBlockWithCount(0xFF, 0xFF, 0xFF, 0xFF, 0x0F);

    assertThatThrownBy(() -> ExecutionData.read(new ByteArrayInputStream(data)))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("probe count")
        .hasMessageContaining("negative");
  }

  @Test
  void aHugeProbeCountWithoutTheProbesIsAnIoExceptionAndAllocatesNothingForIt() throws IOException {
    // FF FF FF FF 07: 2^31 - 1 probes announced, none of them there.
    byte[] data = classBlockWithCount(0xFF, 0xFF, 0xFF, 0xFF, 0x07);

    assertThatThrownBy(() -> ExecutionData.read(new ByteArrayInputStream(data)))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("ends in the middle of block 2");
  }

  private static byte[] classBlockWithCount(int... count) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    java.io.DataOutputStream data = new java.io.DataOutputStream(out);
    data.writeByte(0x01); // header
    data.writeChar(0xC0C0);
    data.writeChar(0x1007);
    data.writeByte(0x11); // class: id, name, then the probe count
    data.writeLong(OPENED);
    data.writeUTF("com/acme/Calc");
    for (int b : count) {
      data.writeByte(b);
    }
    data.flush();
    return out.toByteArray();
  }

  private record Dump(String session, List<org.jacoco.core.data.ExecutionData> classes) {}

  private static Dump dump(String session, org.jacoco.core.data.ExecutionData... classes) {
    return new Dump(session, List.of(classes));
  }

  private static org.jacoco.core.data.ExecutionData probes(
      long id, String name, boolean... probes) {
    return new org.jacoco.core.data.ExecutionData(id, name, probes);
  }

  private static boolean[] pattern(int length) {
    boolean[] probes = new boolean[length];
    for (int i = 0; i < length; i++) {
      probes[i] = i % 3 == 0 || i == length - 1;
    }
    return probes;
  }

  /** Writes dumps the way the JaCoCo agent appends them: a header before every dump. */
  private static byte[] jacoco(Dump... dumps) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (Dump dump : dumps) {
      ExecutionDataWriter writer = new ExecutionDataWriter(out);
      writer.visitSessionInfo(new SessionInfo(dump.session(), 1000, 2000));
      dump.classes().forEach(writer::visitClassExecution);
      writer.flush();
    }
    return out.toByteArray();
  }

  private static ExecutionDataStore load(byte[] data) throws IOException {
    ExecFileLoader loader = new ExecFileLoader();
    loader.load(new ByteArrayInputStream(data));
    SessionInfoStore sessions = loader.getSessionInfoStore();
    assertThat(sessions.getInfos()).isNotEmpty();
    return loader.getExecutionDataStore();
  }
}
