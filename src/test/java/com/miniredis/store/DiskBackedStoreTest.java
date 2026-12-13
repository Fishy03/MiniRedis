package com.miniredis.store;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DiskBackedStoreTest {

  @TempDir
  Path tempDir;

  @Test
  void supportsBasicOperations() throws Exception {
    Path file = tempDir.resolve("data.dat");

    try (DiskBackedStore store = new DiskBackedStore(file)) {
      store.set("a", "one");

      assertEquals("one", store.get("a"));
      assertTrue(store.exists("a"));

      store.delete("a");

      assertFalse(store.exists("a"));
      assertNull(store.get("a"));
    }
  }

  @Test
  void updatesExistingKeys() throws Exception {
    Path file = tempDir.resolve("data.dat");

    try (DiskBackedStore store = new DiskBackedStore(file)) {
      store.set("name", "Yash");
      store.set("name", "MiniRedis");

      assertEquals("MiniRedis", store.get("name"));
    }

    try (DiskBackedStore reopened = new DiskBackedStore(file)) {
      assertEquals("MiniRedis", reopened.get("name"));
    }
  }

  @Test
  void preservesDataAfterReopening() throws Exception {
    Path file = tempDir.resolve("data.dat");

    try (DiskBackedStore first = new DiskBackedStore(file)) {
      first.set("name", "Yash");
      first.set("course", "BCA");
    }

    try (DiskBackedStore second = new DiskBackedStore(file)) {
      assertEquals("Yash", second.get("name"));
      assertEquals("BCA", second.get("course"));
    }
  }

  @Test
  void reportsTtlStates() throws Exception {
    Path file = tempDir.resolve("data.dat");

    try (DiskBackedStore store = new DiskBackedStore(file)) {
      assertEquals(-2, store.ttl("missing"));

      store.set("permanent", "value");
      assertEquals(-1, store.ttl("permanent"));

      store.set("temporary", "value", 30);
      assertTrue(store.ttl("temporary") > 0);
    }
  }

  @Test
  void expiresKeys() throws Exception {
    Path file = tempDir.resolve("data.dat");

    try (DiskBackedStore store = new DiskBackedStore(file)) {
      store.set("temporary", "value", 1);

      Thread.sleep(1200);

      assertNull(store.get("temporary"));
      assertEquals(-2, store.ttl("temporary"));
    }
  }

  @Test
  void persistsExpirationAcrossRestart() throws Exception {
    Path file = tempDir.resolve("data.dat");

    try (DiskBackedStore first = new DiskBackedStore(file)) {
      first.set("temporary", "value", 30);
    }

    try (DiskBackedStore second = new DiskBackedStore(file)) {
      assertEquals("value", second.get("temporary"));
      assertTrue(second.ttl("temporary") > 0);
    }
  }

  @Test
  void recoversFromIncompleteTrailingRecord() throws Exception {
    Path file = tempDir.resolve("data.dat");

    // First write a valid record.
    try (DiskBackedStore store = new DiskBackedStore(file)) {
      store.set("safe", "data");
    }

    // Simulate a crash halfway through another record.
    try (java.io.RandomAccessFile raw = new java.io.RandomAccessFile(file.toFile(), "rw")) {
      raw.seek(raw.length());

      raw.writeInt(5); // Key length
      raw.writeBytes("crash"); // Key
      raw.writeLong(0L); // No expiry
      raw.writeInt(100); // Claims 100 value bytes
      raw.writeBytes("partial"); // Only 7 bytes actually written
    }

    // Reopening should recover the valid record.
    try (DiskBackedStore recovered = new DiskBackedStore(file)) {
      assertEquals("data", recovered.get("safe"));
      assertNull(recovered.get("crash"));
    }
  }

  @Test
  void rollsBackIncompleteWrite() throws Exception {
    Path file = tempDir.resolve("failure.dat");

    class FailingStore extends DiskBackedStore {

      FailingStore(Path path) throws IOException {
        super(path);
      }

      @Override
      void writeRecord(RandomAccessFile target, byte[] keyBytes, byte[] valueBytes, long expiry) throws IOException {
        // Simulate a partial record write.
        target.writeInt(keyBytes.length);
        target.write(keyBytes);

        throw new IOException("Simulated write failure");
      }
    }

    try (FailingStore store = new FailingStore(file)) {
      assertThrows(IllegalStateException.class, () -> store.set("broken", "value"));

      assertNull(store.get("broken"));
      assertEquals(0L, Files.size(file));
    }
  }

  @Test
  void detectsCorruptedRecordChecksum() throws Exception {
    Path file = tempDir.resolve("corrupted.dat");

    // Write a valid versioned record.
    try (DiskBackedStore store = new DiskBackedStore(file)) {
      store.set("safe", "data");
    }

    // Corrupt the first byte of the stored value.
    // Header + key + expiry + value length = 28 bytes.
    try (RandomAccessFile raw = new RandomAccessFile(file.toFile(), "rw")) {
      raw.seek(28);
      int original = raw.readUnsignedByte();
      raw.seek(28);
      raw.writeByte(original ^ 1);
    }

    assertThrows(IOException.class, () -> new DiskBackedStore(file));
  }

  @Test
  void detectsCorruptionInMiddleOfFile() throws Exception {
    Path file = tempDir.resolve("middle-corruption.dat");

    // Write two valid records.
    try (DiskBackedStore store = new DiskBackedStore(file)) {
      store.set("first", "first-value");
      store.set("second", "second-value");
    }

    // Corrupt the first record's value.
    // Record layout:
    // magic(4) + version(4) + keyLength(4) + key(5)
    // + expiry(8) + valueLength(4) = 29 bytes.
    try (RandomAccessFile raw = new RandomAccessFile(file.toFile(), "rw")) {
      raw.seek(29);
      int original = raw.readUnsignedByte();

      raw.seek(29);
      raw.writeByte(original ^ 1);
    }

    // Startup must fail instead of silently discarding records.
    assertThrows(IOException.class, () -> new DiskBackedStore(file));
  }

  @Test
  void supportsLegacyAndVersionedRecordsTogether() throws Exception {
    Path file = tempDir.resolve("mixed-format.dat");

    // First create a legacy-format record manually.
    try (RandomAccessFile raw = new RandomAccessFile(file.toFile(), "rw")) {
      byte[] key = "old".getBytes(java.nio.charset.StandardCharsets.UTF_8);
      byte[] value = "legacy-data".getBytes(java.nio.charset.StandardCharsets.UTF_8);

      raw.writeInt(key.length);
      raw.write(key);
      raw.writeLong(0L); // No expiry
      raw.writeInt(value.length);
      raw.write(value);
    }

    // Open the file and append a new CRC32-protected record.
    try (DiskBackedStore store = new DiskBackedStore(file)) {
      assertEquals("legacy-data", store.get("old"));
      store.set("new", "versioned-data");
    }

    // Reopen and verify both formats are readable.
    try (DiskBackedStore reopened = new DiskBackedStore(file)) {
      assertEquals("legacy-data", reopened.get("old"));
      assertEquals("versioned-data", reopened.get("new"));
    }
  }
}
