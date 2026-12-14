import socket

with socket.create_connection(("127.0.0.1", 6379), timeout=30) as sock:
    reader = sock.makefile("r", encoding="utf-8")
    sock.sendall(b"")
    print(reader.readline().strip())

    for i in range(100):
        command = f"SET demo_ttl_{i:03d} temporary_value EX 3600\n"
        sock.sendall(command.encode())
        response = reader.readline().strip()

        if response != "OK":
            raise RuntimeError(f"Failed at key {i}: {response}")

print("Created 100 expiring test keys.")
