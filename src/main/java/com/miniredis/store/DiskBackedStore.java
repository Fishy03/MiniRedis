package com.miniredis.store;

import java.io.EOFException;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;

public class DiskBackedStore implements Store, AutoCloseable {

  private static final long NO_EXPIRY = 0L;
  private static final int RECORD_MAGIC = 0xB2D15EED;
  private static final int RECORD_VERSION = 1;

  private final RandomAccessFile file;
  private final Map<String, Long> index = new HashMap<>();

  public DiskBackedStore(Path path) throws IOException {
    Path absolute = path.toAbsolutePath();

    if (absolute.getParent() != null) {
      java.nio.file.Files.createDirectories(absolute.getParent());
    }

    RandomAccessFile opened = new RandomAccessFile(absolute.toFile(), "rw");

    this.file = opened;

    try {
      rebuildIndex();
    } catch (IOException | RuntimeException e) {
      try {
        opened.close();
      } catch (IOException closeError) {
        e.addSuppressed(closeError);
      }
      throw e;
    }
  }

  private void rebuildIndex() throws IOException {
    index.clear();

    long position = 0;
    long fileLength = file.length();

    while (position < fileLength) {
      long recordStart = position;

      try {
        Record record = readRecordAt(recordStart, fileLength);

        if (record.deleted) {
          index.remove(record.key);
        } else {
          index.put(record.key, recordStart);
        }

        position = file.getFilePointer();
      } catch (EOFException e) {
        truncateIncompleteRecord(recordStart);
        break;
      }
    }
  }

  private Record readRecordAt(long position, long fileLength) throws IOException {
    file.seek(position);

    if (fileLength - file.getFilePointer() < Integer.BYTES) {
      throw new EOFException();
    }

    int marker = file.readInt();
    boolean versioned = marker == RECORD_MAGIC;

    int keyLength;

    if (versioned) {
      if (fileLength - file.getFilePointer() < Integer.BYTES) {
        throw new EOFException();
      }

      int version = file.readInt();

      if (version != RECORD_VERSION) {
        throw new IOException("Unsupported record version: " + version);
      }

      if (fileLength - file.getFilePointer() < Integer.BYTES) {
        throw new EOFException();
      }

      keyLength = file.readInt();
    } else {
      keyLength = marker;
    }

    if (keyLength < 0) {
      throw new IOException("Invalid key length at " + position);
    }

    if (keyLength > fileLength - file.getFilePointer()) {
      throw new EOFException();
    }

    byte[] keyBytes = new byte[keyLength];
    file.readFully(keyBytes);

    String key = new String(keyBytes, StandardCharsets.UTF_8);

    if (fileLength - file.getFilePointer() < Long.BYTES + Integer.BYTES) {
      throw new EOFException();
    }

    long expiry = file.readLong();
    int valueLength = file.readInt();

    if (valueLength < -1) {
      throw new IOException("Invalid value length at " + position);
    }

    byte[] valueBytes = null;

    if (valueLength >= 0) {
      long requiredBytes = (long) valueLength + (versioned ? Integer.BYTES : 0);

      if (requiredBytes > fileLength - file.getFilePointer()) {
        throw new EOFException();
      }

      valueBytes = new byte[valueLength];
      file.readFully(valueBytes);
    }

    if (versioned) {
      int expectedChecksum = file.readInt();

      CRC32 crc = new CRC32();
      crc.update(keyBytes);
      crc.update(
        ByteBuffer.allocate(Long.BYTES + Integer.BYTES)
          .putLong(expiry)
          .putInt(valueLength)
          .array()
      );

      if (valueBytes != null) {
        crc.update(valueBytes);
      }

      if ((int) crc.getValue() != expectedChecksum) {
        throw new IOException("Checksum mismatch at position " + position);
      }
    }

    return new Record(key, expiry, valueBytes, valueLength == -1);
  }

  private void truncateIncompleteRecord(long recordStart) throws IOException {
    System.out.println("Incomplete record detected. Removing damaged trailing data.");

    file.setLength(recordStart);
    file.getFD().sync();
  }

  private void append(String key, String value, long expiry) throws IOException {
    byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
    byte[] valueBytes = value == null ? null : value.getBytes(StandardCharsets.UTF_8);

    long recordStart = file.length();

    try {
      file.seek(recordStart);

      // Use the helper so writes can be tested independently.
      writeRecord(file, keyBytes, valueBytes, expiry);

      // Flush the complete record before updating the index.
      file.getFD().sync();

      if (valueBytes == null) {
        index.remove(key);
      } else {
        index.put(key, recordStart);
      }
    } catch (IOException writeError) {
      try {
        file.setLength(recordStart);
        file.seek(recordStart);
        file.getFD().sync();
      } catch (IOException rollbackError) {
        writeError.addSuppressed(rollbackError);
      }

      throw writeError;
    }
  }

  private String readValue(String key, long position) throws IOException {
    Record record = readRecordAt(position, file.length());

    if (record.deleted) {
      return null;
    }

    if (record.expiry != NO_EXPIRY && record.expiry <= System.currentTimeMillis()) {
      append(key, null, NO_EXPIRY);
      return null;
    }

    return new String(record.value, StandardCharsets.UTF_8);
  }

  private void requireKey(String key) {
    if (key == null || key.isBlank()) {
      throw new IllegalArgumentException("Key cannot be empty");
    }
  }

  private long expiryFor(String key) {
    Long position = index.get(key);

    if (position == null) {
      return NO_EXPIRY;
    }

    try {
      return readRecordAt(position, file.length()).expiry;
    } catch (IOException e) {
      throw new IllegalStateException("Could not read record", e);
    }
  }

  @Override
  public synchronized void set(String key, String value) {
    requireKey(key);
    try {
      append(key, value, NO_EXPIRY);
    } catch (IOException e) {
      throw new IllegalStateException("Could not save record", e);
    }
  }

  @Override
  public synchronized void set(String key, String value, long ttlSeconds) {
    requireKey(key);

    if (ttlSeconds <= 0) {
      delete(key);
      return;
    }

    long expiry = System.currentTimeMillis() + ttlSeconds * 1000L;

    try {
      append(key, value, expiry);
    } catch (IOException e) {
      throw new IllegalStateException("Could not save record", e);
    }
  }

  @Override
  public synchronized String get(String key) {
    Long position = index.get(key);
    if (position == null) {
      return null;
    }

    try {
      return readValue(key, position);
    } catch (IOException e) {
      throw new IllegalStateException("Could not read record", e);
    }
  }

  @Override
  public synchronized void delete(String key) {
    requireKey(key);

    if (!index.containsKey(key)) {
      return;
    }

    try {
      append(key, null, NO_EXPIRY);
    } catch (IOException e) {
      throw new IllegalStateException("Could not delete record", e);
    }
  }

  @Override
  public synchronized boolean exists(String key) {
    return get(key) != null;
  }

  @Override
  public synchronized boolean expire(String key, long ttlSeconds) {
    String value = get(key);
    if (value == null) {
      return false;
    }

    if (ttlSeconds <= 0) {
      delete(key);
      return true;
    }

    set(key, value, ttlSeconds);
    return true;
  }

  @Override
  public synchronized long ttl(String key) {
    String value = get(key);
    if (value == null) {
      return -2;
    }

    long expiry = expiryFor(key);
    if (expiry == NO_EXPIRY) {
      return -1;
    }

    return Math.max(0, (expiry - System.currentTimeMillis() + 999L) / 1000L);
  }

  @Override
  public synchronized Set<String> keys() {
    Set<String> activeKeys = new HashSet<>(index.keySet());
    Set<String> result = new HashSet<>();

    for (String key : activeKeys) {
      if (get(key) != null) {
        result.add(key);
      }
    }

    return result;
  }

  @Override
  public synchronized Map<String, Long> stats() {
    long persistent = 0;
    long expiring = 0;
    for (String key : new HashSet<>(index.keySet())) {
      long remaining = ttl(key);
      if (remaining == -2) continue;
      if (remaining == -1) persistent++;
      else expiring++;
    }
    Map<String, Long> result = new HashMap<>();
    result.put("keys", persistent + expiring);
    result.put("persistent", persistent);
    result.put("expiring", expiring);
    try {
      result.put("storageBytes", file.length());
    } catch (IOException e) {
      throw new IllegalStateException("Could not read database file size", e);
    }
    return result;
  }

  @Override
  public synchronized void close() throws IOException {
    file.close();
  }

  void writeRecord(RandomAccessFile target, byte[] keyBytes, byte[] valueBytes, long expiry) throws IOException {
    int valueLength = valueBytes == null ? -1 : valueBytes.length;

    target.writeInt(RECORD_MAGIC);
    target.writeInt(RECORD_VERSION);
    target.writeInt(keyBytes.length);
    target.write(keyBytes);
    target.writeLong(expiry);
    target.writeInt(valueLength);

    if (valueBytes != null) {
      target.write(valueBytes);
    }

    CRC32 crc = new CRC32();
    crc.update(keyBytes);
    crc.update(
      ByteBuffer.allocate(Long.BYTES + Integer.BYTES)
        .putLong(expiry)
        .putInt(valueLength)
        .array()
    );

    if (valueBytes != null) {
      crc.update(valueBytes);
    }

    target.writeInt((int) crc.getValue());
  }


  /**
   * Streams a stored value to a length-prefixed output without allocating a byte[]
   * for the complete value. CRC is verified in a first bounded-memory pass.
   */
  @Override
  public synchronized void writeValueTo(String key, DataOutputStream output, int chunkSize) throws IOException {
    requireKey(key);
    if (chunkSize <= 0) throw new IllegalArgumentException("Chunk size must be positive");

    Long position = index.get(key);
    if (position == null) {
      output.writeLong(-1L);
      output.flush();
      return;
    }

    StreamRecord record = inspectRecordForStreaming(position, key, chunkSize);
    if (record == null) {
      output.writeLong(-1L);
      output.flush();
      return;
    }

    output.writeLong(record.valueLength);
    byte[] buffer = new byte[Math.min(chunkSize, 1024 * 1024)];
    long remaining = record.valueLength;
    file.seek(record.valueStart);

    while (remaining > 0) {
      int count = (int) Math.min(buffer.length, remaining);
      file.readFully(buffer, 0, count);
      output.write(buffer, 0, count);
      remaining -= count;
    }
    output.flush();
  }

  private StreamRecord inspectRecordForStreaming(long position, String requestedKey, int chunkSize)
      throws IOException {
    long fileLength = file.length();
    file.seek(position);

    if (fileLength - file.getFilePointer() < Integer.BYTES) throw new EOFException("Incomplete record");
    int marker = file.readInt();
    boolean versioned = marker == RECORD_MAGIC;
    int keyLength;

    if (versioned) {
      if (fileLength - file.getFilePointer() < 2L * Integer.BYTES) throw new EOFException("Incomplete header");
      int version = file.readInt();
      if (version != RECORD_VERSION) throw new IOException("Unsupported record version: " + version);
      keyLength = file.readInt();
    } else {
      keyLength = marker;
    }

    if (keyLength < 0 || keyLength > fileLength - file.getFilePointer()) {
      throw new IOException("Invalid key length at " + position);
    }

    byte[] keyBytes = new byte[keyLength];
    file.readFully(keyBytes);
    String storedKey = new String(keyBytes, StandardCharsets.UTF_8);
    if (!requestedKey.equals(storedKey)) throw new IOException("Index points to a different key record");

    if (fileLength - file.getFilePointer() < Long.BYTES + Integer.BYTES) {
      throw new EOFException("Incomplete value header");
    }

    long expiry = file.readLong();
    int valueLength = file.readInt();
    long valueStart = file.getFilePointer();

    if (valueLength == -1) return null;
    if (valueLength < 0 || (long) valueLength > fileLength - valueStart) {
      throw new IOException("Invalid value length at " + position);
    }

    long checksumPosition = valueStart + valueLength;
    if (versioned && checksumPosition + Integer.BYTES > fileLength) {
      throw new EOFException("Incomplete record checksum");
    }

    if (expiry != NO_EXPIRY && expiry <= System.currentTimeMillis()) {
      append(requestedKey, null, NO_EXPIRY);
      return null;
    }

    if (versioned) {
      CRC32 crc = new CRC32();
      crc.update(keyBytes);
      crc.update(ByteBuffer.allocate(Long.BYTES + Integer.BYTES)
          .putLong(expiry).putInt(valueLength).array());

      byte[] buffer = new byte[Math.min(chunkSize, 1024 * 1024)];
      file.seek(valueStart);
      long remaining = valueLength;
      while (remaining > 0) {
        int count = (int) Math.min(buffer.length, remaining);
        file.readFully(buffer, 0, count);
        crc.update(buffer, 0, count);
        remaining -= count;
      }

      file.seek(checksumPosition);
      int expectedChecksum = file.readInt();
      if ((int) crc.getValue() != expectedChecksum) {
        throw new IOException("Checksum mismatch at position " + position);
      }
    }

    return new StreamRecord(valueStart, valueLength);
  }

  private static final class StreamRecord {
    final long valueStart;
    final int valueLength;

    StreamRecord(long valueStart, int valueLength) {
      this.valueStart = valueStart;
      this.valueLength = valueLength;
    }
  }

  private static class Record {

    final String key;
    final long expiry;
    final byte[] value;
    final boolean deleted;

    Record(String key, long expiry, byte[] value, boolean deleted) {
      this.key = key;
      this.expiry = expiry;
      this.value = value;
      this.deleted = deleted;
    }
  }
}
