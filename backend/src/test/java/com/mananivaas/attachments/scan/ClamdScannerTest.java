package com.mananivaas.attachments.scan;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

class ClamdScannerTest {

    static ClamdScanner scanner(int port, Duration timeout) {
        return new ClamdScanner(new ScanProperties("clamd", "127.0.0.1", port, timeout, null));
    }

    @Test
    void streamsInChunksAndReportsVerdicts() throws Exception {
        try (StubClamd clamd = new StubClamd()) {
            ClamdScanner s = scanner(clamd.port(), Duration.ofSeconds(2));
            byte[] big = new byte[200_000]; // several 64 KB chunks
            Arrays.fill(big, (byte) 'a');
            assertThat(s.scan(big)).isEqualTo(MalwareScanner.Result.clean());
            assertThat(clamd.lastLength).isEqualTo(200_000);

            byte[] infected = ("%PDF-1.4 " + StubClamd.MARKER).getBytes(StandardCharsets.US_ASCII);
            assertThat(s.scan(infected)).isEqualTo(MalwareScanner.Result.infected("Test.Malware.Marker"));

            clamd.mode = StubClamd.Mode.ERROR;
            assertThat(s.scan(big)).isEqualTo(MalwareScanner.Result.error("SCANNER_SIZE_LIMIT"));

            clamd.mode = StubClamd.Mode.HANG;
            assertThat(scanner(clamd.port(), Duration.ofMillis(300)).scan(big)).isEqualTo(MalwareScanner.Result.error("SCANNER_TIMEOUT"));
        }
    }

    @Test
    void unreachableScannerIsAnErrorNotAPass() throws Exception {
        int freePort;
        try (ServerSocket probe = new ServerSocket(0)) {
            freePort = probe.getLocalPort();
        }
        assertThat(scanner(freePort, Duration.ofMillis(500)).scan(new byte[] {1}).verdict()).isEqualTo(MalwareScanner.Verdict.ERROR);
    }

    @Test
    void parsesClamdReplies() {
        assertThat(ClamdScanner.parse("stream: OK")).isEqualTo(MalwareScanner.Result.clean());
        assertThat(ClamdScanner.parse("stream: Win.Test.EICAR_HDB-1 FOUND")).isEqualTo(MalwareScanner.Result.infected("Win.Test.EICAR_HDB-1"));
        assertThat(ClamdScanner.parse("INSTREAM size limit exceeded. ERROR").detail()).isEqualTo("SCANNER_SIZE_LIMIT");
        assertThat(ClamdScanner.parse("").verdict()).isEqualTo(MalwareScanner.Verdict.ERROR);
        assertThat(ClamdScanner.parse("stream: OK FOUND").verdict()).isEqualTo(MalwareScanner.Verdict.INFECTED);
    }
}
