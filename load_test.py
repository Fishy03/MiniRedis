import socket
import time

HOST = "127.0.0.1"
PORT = 6379

COUNT = 520
VALUE_SIZE = 1024 * 1024  # 1 MiB

value = "X" * VALUE_SIZE

with socket.create_connection((HOST, PORT), timeout=30) as sock:
    reader = sock.makefile("r", encoding="utf-8", newline="\n")
    writer = sock.makefile("w", encoding="utf-8", newline="\n")

    greeting = reader.readline()
    print("Connected:", greeting.strip())

    for i in range(COUNT):
        key = f"demo_large_{i:04d}"
        command = f"SET {key} {value}\n"
        sock.sendall(command.encode("utf-8"))

        response = reader.readline().strip()
        if response != "OK":
            raise RuntimeError(f"Failed at {key}: {response}")

        if (i + 1) % 25 == 0:
            print(f"Stored {i + 1}/{COUNT} large values")

    print("Large dataset generation complete.")
