package com.botshop.payment.qr;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class VietQrQuickLinkImageProviderTest {

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void springCreatesProviderUsingConfiguredConstructor() {
        new ApplicationContextRunner()
                .withBean(VietQrQuickLinkImageProvider.class)
                .withPropertyValues(
                        "app.vietqr.base-url=https://example.test/image",
                        "app.vietqr.template=compact2",
                        "app.vietqr.connect-timeout-ms=1000",
                        "app.vietqr.read-timeout-ms=2000",
                        "app.vietqr.max-image-bytes=1024")
                .run(context -> {
                    assertTrue(context.isRunning());
                    assertEquals(1, context.getBeansOfType(VietQrQuickLinkImageProvider.class).size());
                });
    }

    @Test
    void warmUpSvgConversionDoesNotCallVietQr() {
        VietQrQuickLinkImageProvider provider = new VietQrQuickLinkImageProvider(HttpClient.newHttpClient(),
                "https://example.test/image", "compact2", Duration.ofSeconds(2), 1024 * 1024);

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(provider::warmUpSvgConversion);
    }

    @Test
    void generateUsesBankCodeAndReturnsDownloadedPng() throws Exception {
        byte[] png = new byte[] { 1, 2, 3, 4 };
        AtomicReference<String> requestedUri = new AtomicReference<>();
        startServer(exchange -> {
            requestedUri.set(exchange.getRequestURI().toString());
            exchange.getResponseHeaders().set("Content-Type", "image/png");
            exchange.sendResponseHeaders(200, png.length);
            exchange.getResponseBody().write(png);
            exchange.close();
        });

        QrImage result = provider(1024).generate("MB", "0123456789", "NGUYEN VAN A",
                new BigDecimal("50000"), "ORD 123");

        assertArrayEquals(png, result.content());
        assertEquals("vietqr.png", result.fileName());
        assertTrue(requestedUri.get().startsWith("/image/MB-0123456789-compact2.png?"));
        assertTrue(requestedUri.get().contains("amount=50000"));
        assertTrue(requestedUri.get().contains("addInfo=ORD+123"));
        assertTrue(requestedUri.get().contains("accountName=NGUYEN+VAN+A"));
    }

    @Test
    void generateRejectsNonImageResponse() throws Exception {
        startServer(exchange -> {
            byte[] body = "error".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> provider(1024).generate("MB", "0123456789", "A",
                        new BigDecimal("50000"), "ORD123"));

        assertEquals("VietQR returned unsupported content type", error.getMessage());
    }

    @Test
    void generateConvertsSvgResponseToPng() throws Exception {
        byte[] svg = ("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"20\" height=\"20\">"
                + "<rect width=\"20\" height=\"20\" fill=\"black\"/></svg>")
                .getBytes(StandardCharsets.UTF_8);
        startServer(exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "image/svg+xml; charset=utf-8");
            exchange.sendResponseHeaders(200, svg.length);
            exchange.getResponseBody().write(svg);
            exchange.close();
        });

        QrImage result = provider(1024 * 1024).generate("MB", "0123456789", "A",
                new BigDecimal("50000"), "ORD123");

        assertEquals("vietqr.png", result.fileName());
        byte[] png = result.content();
        assertTrue(png.length > 8);
        assertArrayEquals(new byte[] { (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a },
                java.util.Arrays.copyOf(png, 8));
    }

    @Test
    void generateConvertsVietQrStyleSvg2ImageHrefToPng() throws Exception {
        String embeddedPng = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=";
        byte[] svg = ("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"20\" height=\"20\">"
                + "<image x=\"0\" y=\"0\" width=\"20\" height=\"20\" href=\"data:image/png;base64,"
                + embeddedPng + "\"/></svg>").getBytes(StandardCharsets.UTF_8);
        startServer(exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "image/svg+xml");
            exchange.sendResponseHeaders(200, svg.length);
            exchange.getResponseBody().write(svg);
            exchange.close();
        });

        QrImage result = provider(1024 * 1024).generate("MB", "0123456789", "A",
                new BigDecimal("50000"), "ORD123");

        assertEquals("vietqr.png", result.fileName());
        assertArrayEquals(new byte[] { (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a },
                java.util.Arrays.copyOf(result.content(), 8));
    }

    @Test
    void generateRejectsOversizedResponse() throws Exception {
        startServer(exchange -> {
            byte[] body = new byte[] { 1, 2, 3, 4 };
            exchange.getResponseHeaders().set("Content-Type", "image/png");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        assertThrows(IllegalStateException.class,
                () -> provider(3).generate("MB", "0123456789", "A",
                        new BigDecimal("50000"), "ORD123"));
    }

    private VietQrQuickLinkImageProvider provider(int maxImageBytes) {
        return new VietQrQuickLinkImageProvider(HttpClient.newHttpClient(),
                "http://localhost:" + server.getAddress().getPort() + "/image",
                "compact2", Duration.ofSeconds(2), maxImageBytes);
    }

    private void startServer(com.sun.net.httpserver.HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/image", handler);
        server.start();
    }
}
