package com.mananivaas.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.mananivaas.support.AbstractIntegrationTest;

/**
 * Real HTTP through Tomcat's RemoteIpValve (ADR-0014). The test client connects from 127.0.0.1, i.e. it plays the
 * trusted reverse proxy, which appends the real client address to X-Forwarded-For. Whatever a client puts at the
 * start of the header is ignored. Test profile limit: 20 per minute.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ClientIpIT extends AbstractIntegrationTest {

    @LocalServerPort
    int port;

    final HttpClient http = HttpClient.newHttpClient();

    int login(String forwardedFor, int i) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
                .header("Content-Type", "application/json")
                .header("X-Forwarded-For", forwardedFor)
                .POST(HttpRequest.BodyPublishers.ofString("{\"identifier\":\"nobody" + i + "@example.org\",\"password\":\"x-wrong-pass\"}"))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    void rotatingSpoofedForwardedForValuesDoNotEscapeTheLimit() throws Exception {
        int status = 0;
        for (int i = 0; i < 21; i++) {
            // client-supplied value first, real client (as appended by the proxy) last
            status = login("203.0.113." + i + ", 198.51.100.7", i);
            if (i < 20) {
                assertThat(status).as("attempt " + i).isEqualTo(401);
            }
        }
        assertThat(status).isEqualTo(429);
        // a different real client has its own budget
        assertThat(login("203.0.113.99, 198.51.100.8", 99)).isEqualTo(401);
    }
}
