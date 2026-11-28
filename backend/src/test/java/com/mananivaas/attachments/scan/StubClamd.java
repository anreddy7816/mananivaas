package com.mananivaas.attachments.scan;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Minimal clamd INSTREAM server for tests. Reports {@code Test.Malware.Marker FOUND} when the stream contains
 * {@link #MARKER} (a harmless string: the real EICAR file is deliberately not stored in the repository, as desktop
 * antivirus would quarantine the test sources). Modes simulate a scanner error or a hang.
 */
public final class StubClamd implements AutoCloseable {
    public static final String MARKER = "MALWARE-TEST-MARKER-0f3c";

    public enum Mode { NORMAL, ERROR, HANG }

    private final ServerSocket server;
    private final Thread thread;
    public volatile Mode mode = Mode.NORMAL;
    public final AtomicInteger scans = new AtomicInteger();
    public volatile int lastLength = -1;

    public StubClamd() throws IOException {
        server = new ServerSocket(0);
        thread = new Thread(this::serve, "stub-clamd");
        thread.setDaemon(true);
        thread.start();
    }

    public int port() {
        return server.getLocalPort();
    }

    private void serve() {
        while (!server.isClosed()) {
            try (Socket s = server.accept()) {
                handle(s);
            } catch (IOException e) {
                // closed or client went away
            }
        }
    }

    private void handle(Socket s) throws IOException {
        DataInputStream in = new DataInputStream(s.getInputStream());
        byte[] cmd = new byte[10];
        in.readFully(cmd);
        if (!"zINSTREAM\0".equals(new String(cmd, StandardCharsets.US_ASCII))) {
            reply(s.getOutputStream(), "UNKNOWN COMMAND");
            return;
        }
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        int len;
        while ((len = in.readInt()) > 0) {
            byte[] chunk = new byte[len];
            in.readFully(chunk);
            data.write(chunk);
        }
        scans.incrementAndGet();
        lastLength = data.size();
        switch (mode) {
            case HANG -> {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            case ERROR -> reply(s.getOutputStream(), "INSTREAM size limit exceeded. ERROR");
            case NORMAL -> reply(s.getOutputStream(),
                    data.toString(StandardCharsets.ISO_8859_1).contains(MARKER) ? "stream: Test.Malware.Marker FOUND" : "stream: OK");
        }
    }

    private static void reply(OutputStream out, String text) throws IOException {
        out.write((text + "\0").getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    @Override
    public void close() throws IOException {
        server.close();
    }
}
