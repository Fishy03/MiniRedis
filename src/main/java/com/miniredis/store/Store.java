package com.miniredis.store;

import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Set;
import java.util.Map;

/** Common operations supported by MiniRedis storage engines. */
public interface Store {
    Set<String> keys();
    Map<String, Long> stats();
    void set(String key, String value);
    void set(String key, String value, long ttlSeconds);
    String get(String key);
    void delete(String key);
    boolean exists(String key);
    boolean expire(String key, long ttlSeconds);
    long ttl(String key);

    /**
     * Writes a value using a length-prefixed binary response.
     * The first 8 bytes are the value length (-1 means missing), followed by UTF-8 bytes.
     */
    void writeValueTo(String key, DataOutputStream output, int chunkSize) throws IOException;
}
