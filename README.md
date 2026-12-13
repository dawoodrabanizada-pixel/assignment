# Java TCP File Transfer

A simple Java TCP client/server application. The client sends a filename, file size,
and file bytes. The server validates the metadata and stores the upload in
`received-files/`.

## Requirements

- Java 8 or newer
- No external libraries required

## Compile

From this project directory:

```bash
mkdir -p out
javac -d out src/main/java/filetransfer/*.java
```

## Run the server

```bash
java -cp out filetransfer.FileTransferServer
```

The server listens on TCP port `5001`. You can specify another port:

```bash
java -cp out filetransfer.FileTransferServer 6000
```

## Run the client

In another terminal:

```bash
java -cp out filetransfer.FileTransferClient localhost /path/to/file.txt
```

Optional port:

```bash
java -cp out filetransfer.FileTransferClient localhost /path/to/file.txt 6000
```

The server creates `received-files/` automatically. It refuses an existing
destination file rather than overwriting it.

## Protocol

One connection transfers one file. The client writes these fields in order:

1. `writeUTF(filename)` — filename only, not a full path.
2. `writeLong(fileSize)` — number of file bytes.
3. Exactly `fileSize` raw bytes.

After receiving the declared number of bytes, the server replies with:

1. `writeBoolean(success)`
2. `writeUTF(message)`

Both sides use `DataInputStream` / `DataOutputStream`. File data is copied
using buffered file streams and a fixed 8 KiB byte array.

## Safety and error handling

- Server rejects blank/path-containing filenames and negative or over-50-MiB sizes.
- Files are written to a temporary `.part` file and moved into place only after
  the full declared number of bytes arrives.
- Existing files are not intentionally overwritten.
- Premature EOF is treated as an incomplete upload; the temporary file is deleted.
- Try-with-resources closes sockets and streams on success and failure.
- The server handles clients concurrently using a thread pool.

## Notes

This is a classroom example, not a production file-sharing service. It does not
authenticate clients or encrypt traffic. Use it only on a trusted network.
For production, add authentication, TLS, quotas/rate limits, and stronger
content/type validation. A client-side file changing during transfer can also
cause a size mismatch; the server will wait for the declared byte count and
treat a premature disconnect as an incomplete upload.
