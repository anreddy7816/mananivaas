package com.mananivaas.attachments.scan;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ClamAV daemon client using the documented clamd INSTREAM command (clamd(8)): {@code zINSTREAM\0}, then chunks of
 * {@code <4-byte big-endian length><data>}, ended by a zero-length chunk. Replies: {@code stream: OK},
 * {@code stream: <signature> FOUND}, or {@code ... ERROR} (e.g. size limit exceeded). One connection per scan.
 */
public class ClamdScanner implements MalwareScanner {
    private static final Logger log = LoggerFactory.getLogger(ClamdScanner.class);
    private static final int CHUNK = 64 * 1024;

    private final String host;
    private final int port;
    private final int timeoutMs;

    public ClamdScanner(ScanProperties props) {
        this.host = props.host();
        this.port = props.port();
        this.timeoutMs = (int) props.timeout().toMillis();
    }

    @Override
    public Result scan(byte[] content) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            s.setSoTimeout(timeoutMs);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            out.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            for (int off = 0; off < content.length; off += CHUNK) {
                int len = Math.min(CHUNK, content.length - off);
                out.writeInt(len);
                out.write(content, off, len);
            }
            out.writeInt(0);
            out.flush();
            return parse(readReply(s.getInputStream()));
        } catch (SocketTimeoutException e) {
            log.warn("Malware scanner timed out");
            return Result.error("SCANNER_TIMEOUT");
        } catch (IOException e) {
            log.warn("Malware scanner unavailable: {}", e.getClass().getSimpleName());
            return Result.error("SCANNER_UNAVAILABLE");
        }
    }

    /** Reads up to the NUL terminator (z-commands) or end of stream. */
    private static String readReply(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1 && b != 0) {
            buf.write(b);
            if (buf.size() > 1024) {
                break;
            }
        }
        return buf.toString(StandardCharsets.US_ASCII).trim();
    }

    static Result parse(String reply) {
        if (reply.endsWith(" FOUND")) {
            String sig = reply.substring(reply.indexOf(':') + 1, reply.length() - " FOUND".length()).trim();
            return Result.infected(sig.isEmpty() ? "UNKNOWN" : sig.length() > 200 ? sig.substring(0, 200) : sig);
        }
        if (reply.endsWith(" ERROR") && reply.contains("size limit exceeded")) {
            return Result.error("SCANNER_SIZE_LIMIT");
        }
        if (reply.equals("stream: OK")) {
            return Result.clean();
        }
        return Result.error("SCANNER_ERROR");
    }
}
