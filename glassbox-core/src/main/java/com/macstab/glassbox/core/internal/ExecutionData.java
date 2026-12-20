/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads and writes the execution data file format of JaCoCo ({@code *.exec}), version {@code
 * 0x1007}: the only version JaCoCo writes and reads since 0.7.5.
 *
 * <p>A file is a sequence of blocks, each starting with its type byte:
 *
 * <ul>
 *   <li>{@code 0x01} header: the magic number {@code 0xC0C0} and the format version, both 16-bit;
 *       every dump appended to a file starts with one,
 *   <li>{@code 0x10} session info: the session id (modified UTF-8 with a 16-bit length, as {@link
 *       DataOutputStream#writeUTF}), start and dump time (64-bit),
 *   <li>{@code 0x11} execution data of one class: class id (64-bit), class name (UTF) and the
 *       probes: their count as a variable-length integer (7 bits per byte, least significant group
 *       first, high bit set on every byte but the last), then the probes packed 8 to a byte, first
 *       probe in the lowest bit.
 * </ul>
 *
 * <p>All numbers are big-endian. The first block must be a header. An unknown block type or format
 * version is an error, so data of a future format is never rewritten with the wrong layout.
 */
public final class ExecutionData {

  /** The format version this class reads and writes. */
  public static final int VERSION = 0x1007;

  private static final int MAGIC = 0xC0C0;
  private static final byte HEADER = 0x01;
  private static final byte SESSION = 0x10;
  private static final byte CLASS = 0x11;

  private ExecutionData() {}

  /** A block of an execution data file. */
  public sealed interface Block permits Header, Session, ClassData {}

  /**
   * The header of a dump.
   *
   * @param version the format version
   */
  public record Header(int version) implements Block {}

  /**
   * The session a dump belongs to.
   *
   * @param id the session id
   * @param start start time in milliseconds since the epoch
   * @param dump dump time in milliseconds since the epoch
   */
  public record Session(String id, long start, long dump) implements Block {}

  /**
   * The probes of one class.
   *
   * @param id the class id ({@link ClassId})
   * @param name the internal class name
   * @param probes the probes; {@code true} if executed
   */
  public record ClassData(long id, String name, boolean[] probes) implements Block {}

  /**
   * Reads every block.
   *
   * @param in the data, read to its end
   * @return the blocks in file order; empty for empty data
   * @throws IOException if the data is not execution data of version {@link #VERSION}, or ends in
   *     the middle of a block
   */
  public static List<Block> read(InputStream in) throws IOException {
    DataInputStream data = new DataInputStream(new BufferedInputStream(in));
    List<Block> blocks = new ArrayList<>();
    int type;
    while ((type = data.read()) != -1) {
      if (blocks.isEmpty() && type != HEADER) {
        throw new IOException(
            "not JaCoCo execution data: it starts with 0x%02X instead of a header block"
                .formatted(type));
      }
      try {
        blocks.add(
            switch (type) {
              case HEADER -> readHeader(data);
              case SESSION -> new Session(data.readUTF(), data.readLong(), data.readLong());
              case CLASS -> new ClassData(data.readLong(), data.readUTF(), readProbes(data));
              default ->
                  throw new IOException(
                      "unknown block type 0x%02X at block %d; GlassBox reads the JaCoCo execution"
                              .formatted(type, blocks.size() + 1)
                          + " data format 0x%04X only".formatted(VERSION));
            });
      } catch (EOFException e) {
        throw new IOException(
            "the data ends in the middle of block %d; was it still being written?"
                .formatted(blocks.size() + 1),
            e);
      }
    }
    return blocks;
  }

  /**
   * Writes blocks.
   *
   * @param blocks the blocks, starting with a header
   * @param out the target
   * @throws IOException if writing fails
   */
  public static void write(List<Block> blocks, OutputStream out) throws IOException {
    DataOutputStream data = new DataOutputStream(new BufferedOutputStream(out));
    for (Block block : blocks) {
      if (block instanceof Header header) {
        data.writeByte(HEADER);
        data.writeChar(MAGIC);
        data.writeChar(header.version());
      } else if (block instanceof Session session) {
        data.writeByte(SESSION);
        data.writeUTF(session.id());
        data.writeLong(session.start());
        data.writeLong(session.dump());
      } else {
        // Block is sealed: what is neither a header nor a session is class data.
        ClassData probes = (ClassData) block;
        data.writeByte(CLASS);
        data.writeLong(probes.id());
        data.writeUTF(probes.name());
        writeProbes(probes.probes(), data);
      }
    }
    data.flush();
  }

  /**
   * Writes blocks to a byte array.
   *
   * @param blocks the blocks, starting with a header
   * @return the file content
   */
  public static byte[] toBytes(List<Block> blocks) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try {
      write(blocks, out);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out.toByteArray();
  }

  /**
   * Replaces class ids. Within one dump (the class blocks between two header or session blocks),
   * classes that end up with the same id are merged into the first one: a probe is executed if it
   * is executed in any of them. Headers, sessions and the order of the blocks stay as they are.
   *
   * @param blocks the blocks
   * @param ids the replacement for each id that changes
   * @return the translated blocks; equal to the input if no id changes and no class was merged
   * @throws IOException if merged classes differ in name or number of probes
   */
  public static List<Block> translate(List<Block> blocks, Map<Long, Long> ids) throws IOException {
    List<Block> result = new ArrayList<>(blocks.size());
    Map<Long, Integer> dump = new LinkedHashMap<>();
    for (Block block : blocks) {
      if (!(block instanceof ClassData probes)) {
        dump.clear();
        result.add(block);
        continue;
      }
      long id = ids.getOrDefault(probes.id(), probes.id());
      Integer first = dump.get(id);
      if (first == null) {
        dump.put(id, result.size());
        result.add(id == probes.id() ? probes : new ClassData(id, probes.name(), probes.probes()));
      } else {
        result.set(first, merge((ClassData) result.get(first), probes));
      }
    }
    return result;
  }

  private static ClassData merge(ClassData into, ClassData other) throws IOException {
    if (!into.name().equals(other.name()) || into.probes().length != other.probes().length) {
      throw new IOException(
          "class id %016x stands for %s with %d probes and for %s with %d probes; these cannot be"
                  .formatted(
                      into.id(),
                      into.name(),
                      into.probes().length,
                      other.name(),
                      other.probes().length)
              + " merged");
    }
    boolean[] probes = into.probes().clone();
    for (int i = 0; i < probes.length; i++) {
      probes[i] |= other.probes()[i];
    }
    return new ClassData(into.id(), into.name(), probes);
  }

  private static Header readHeader(DataInputStream data) throws IOException {
    int magic = data.readChar();
    if (magic != MAGIC) {
      throw new IOException(
          "not JaCoCo execution data: magic number 0x%04X instead of 0x%04X"
              .formatted(magic, MAGIC));
    }
    int version = data.readChar();
    if (version != VERSION) {
      throw new IOException(
          ("JaCoCo execution data format 0x%04X; GlassBox reads format 0x%04X (JaCoCo 0.7.5 and"
                  + " later) only")
              .formatted(version, VERSION));
    }
    return new Header(version);
  }

  private static boolean[] readProbes(DataInputStream data) throws IOException {
    int count = readVarInt(data);
    if (count < 0) {
      throw new IOException(
          "probe count %s is negative as a 32-bit number: the data is corrupt"
              .formatted(Integer.toUnsignedString(count)));
    }
    // The packed probes are read before anything of that size is allocated for the unpacked
    // ones, so a corrupt count over a short file fails at the end of the data, not at an
    // allocation of the announced size.
    byte[] packed = readPacked(data, (count + 7L) / 8);
    boolean[] probes = new boolean[count];
    for (int i = 0; i < probes.length; i++) {
      probes[i] = (packed[i / 8] & (1 << (i % 8))) != 0;
    }
    return probes;
  }

  /** Reads {@code length} bytes in chunks, so the buffer never outgrows the data that exists. */
  private static byte[] readPacked(DataInputStream data, long length) throws IOException {
    ByteArrayOutputStream packed = new ByteArrayOutputStream((int) Math.min(length, 8192));
    byte[] chunk = new byte[8192];
    for (long left = length; left > 0; ) {
      int read = data.read(chunk, 0, (int) Math.min(left, chunk.length));
      if (read < 0) {
        throw new EOFException();
      }
      packed.write(chunk, 0, read);
      left -= read;
    }
    return packed.toByteArray();
  }

  private static void writeProbes(boolean[] probes, DataOutputStream data) throws IOException {
    writeVarInt(probes.length, data);
    int buffer = 0;
    for (int i = 0; i < probes.length; i++) {
      if (probes[i]) {
        buffer |= 1 << (i % 8);
      }
      if (i % 8 == 7 || i == probes.length - 1) {
        data.writeByte(buffer);
        buffer = 0;
      }
    }
  }

  private static int readVarInt(DataInputStream data) throws IOException {
    int value = 0;
    for (int shift = 0; ; shift += 7) {
      if (shift > 28) {
        throw new IOException("probe count does not fit into 32 bits");
      }
      int next = data.readUnsignedByte();
      value |= (next & 0x7F) << shift;
      if ((next & 0x80) == 0) {
        return value;
      }
    }
  }

  private static void writeVarInt(int value, DataOutputStream data) throws IOException {
    int rest = value;
    while ((rest & ~0x7F) != 0) {
      data.writeByte(0x80 | (rest & 0x7F));
      rest >>>= 7;
    }
    data.writeByte(rest);
  }
}
