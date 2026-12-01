package com.botshop.payment.qr;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.batik.transcoder.TranscoderException;
import org.apache.batik.transcoder.TranscoderInput;
import org.apache.batik.transcoder.TranscoderOutput;
import org.apache.batik.transcoder.image.PNGTranscoder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class VietQrQuickLinkImageProvider implements PaymentQrImageProvider {
    private static final Pattern BANK_ID_PATTERN = Pattern.compile("[A-Za-z0-9]{2,20}");
    private static final Pattern ACCOUNT_NUMBER_PATTERN = Pattern.compile("[A-Za-z0-9]{1,19}");
    private static final Pattern TEMPLATE_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,30}");
    private static final Set<String> RASTER_IMAGE_TYPES = Set.of("image/png", "image/jpeg");
    private static final String SVG_IMAGE_TYPE = "image/svg+xml";
    private static final byte[] SVG_WARMUP_IMAGE = ("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1\" height=\"1\">"
            + "<image width=\"1\" height=\"1\" href=\"data:image/png;base64,"
            + "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
            + "\"/></svg>").getBytes(StandardCharsets.UTF_8);

    private final HttpClient httpClient;
    private final String baseUrl;
    private final String template;
    private final Duration requestTimeout;
    private final int maxImageBytes;

    @Autowired
    public VietQrQuickLinkImageProvider(
            @Value("${app.vietqr.base-url}") String baseUrl,
            @Value("${app.vietqr.template}") String template,
            @Value("${app.vietqr.connect-timeout-ms}") long connectTimeoutMs,
            @Value("${app.vietqr.read-timeout-ms}") long requestTimeoutMs,
            @Value("${app.vietqr.max-image-bytes}") int maxImageBytes) {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofMillis(connectTimeoutMs))
                        .followRedirects(HttpClient.Redirect.NORMAL).build(),
                baseUrl, template, Duration.ofMillis(requestTimeoutMs), maxImageBytes);
    }

    VietQrQuickLinkImageProvider(HttpClient httpClient, String baseUrl, String template,
            Duration requestTimeout, int maxImageBytes) {
        this.httpClient = httpClient;
        this.baseUrl = stripTrailingSlash(baseUrl);
        this.template = requireMatch("template", template, TEMPLATE_PATTERN);
        this.requestTimeout = requestTimeout;
        this.maxImageBytes = maxImageBytes;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void scheduleWarmUpSvgConversion() {
        java.util.concurrent.CompletableFuture.runAsync(this::warmUpSvgConversion);
    }

    public void warmUpSvgConversion() {
        long startedAt = System.nanoTime();
        try {
            convertSvgToPng(SVG_WARMUP_IMAGE);
            log.info("VietQR SVG converter warm-up completed: durationMs={}", elapsedMillis(startedAt));
        } catch (RuntimeException e) {
            log.warn("VietQR SVG converter warm-up failed; the first QR request will initialize it instead: {}",
                    e.getMessage());
        }
    }

    @Override
    public QrImage generate(String bankId, String accountNumber, String accountName,
            BigDecimal amount, String transferContent) {
        String safeBankId = requireMatch("bankId", bankId, BANK_ID_PATTERN);
        String safeAccountNumber = requireMatch("accountNumber", accountNumber, ACCOUNT_NUMBER_PATTERN);
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }

        URI uri = URI.create(baseUrl + "/" + safeBankId + "-" + safeAccountNumber + "-" + template
                + ".png?amount=" + amount.toPlainString()
                + "&addInfo=" + encode(transferContent)
                + "&accountName=" + encode(accountName));
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(requestTimeout)
                .header("Accept", "image/png,image/jpeg,image/svg+xml").GET().build();

        try {
            long downloadStartedAt = System.nanoTime();
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            long downloadMs = elapsedMillis(downloadStartedAt);
            if (response.statusCode() != 200) {
                throw new IllegalStateException("VietQR returned HTTP " + response.statusCode()
                        + " after " + downloadMs + "ms");
            }
            String contentType = response.headers().firstValue("Content-Type").orElse("")
                    .split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
            if (!RASTER_IMAGE_TYPES.contains(contentType) && !SVG_IMAGE_TYPE.equals(contentType)) {
                throw new IllegalStateException("VietQR returned unsupported content type");
            }
            byte[] image = response.body();
            log.info("VietQR download completed: bankId={}, durationMs={}, contentType={}, bytes={}",
                    safeBankId, downloadMs, contentType, image.length);
            if (image.length == 0 || image.length > maxImageBytes) {
                throw new IllegalStateException("VietQR image size is invalid");
            }
            if (SVG_IMAGE_TYPE.equals(contentType)) {
                return new QrImage(convertSvgToPng(image), "vietqr.png");
            }
            return new QrImage(image, contentType.equals("image/jpeg") ? "vietqr.jpg" : "vietqr.png");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while downloading VietQR image", e);
        } catch (IOException e) {
            throw new IllegalStateException("Unable to download VietQR image", e);
        }
    }

    private byte[] convertSvgToPng(byte[] svg) {
        long conversionStartedAt = System.nanoTime();
        byte[] batikCompatibleSvg = makeSvgImagesBatikCompatible(svg);
        try (ByteArrayInputStream input = new ByteArrayInputStream(batikCompatibleSvg);
                ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            PNGTranscoder transcoder = new PNGTranscoder();
            transcoder.transcode(new TranscoderInput(input), new TranscoderOutput(output));
            byte[] png = output.toByteArray();
            if (png.length == 0 || png.length > maxImageBytes) {
                throw new IllegalStateException("Converted VietQR image size is invalid");
            }
            log.info("VietQR SVG conversion completed: durationMs={}, inputBytes={}, outputBytes={}",
                    elapsedMillis(conversionStartedAt), svg.length, png.length);
            return png;
        } catch (IOException | TranscoderException e) {
            throw new IllegalStateException("Unable to convert VietQR SVG to PNG", e);
        }
    }

    private static long elapsedMillis(long startedAt) {
        return Duration.ofNanos(System.nanoTime() - startedAt).toMillis();
    }

    private static byte[] makeSvgImagesBatikCompatible(byte[] svg) {
        String content = new String(svg, StandardCharsets.UTF_8);
        if (!content.contains("<image") || !content.matches("(?s).*<image\\b[^>]*\\shref=.*")) {
            return svg;
        }
        if (!content.contains("xmlns:xlink=")) {
            content = content.replaceFirst("<svg\\b",
                    "<svg xmlns:xlink=\"http://www.w3.org/1999/xlink\"");
        }
        content = content.replaceAll("(<image\\b[^>]*?\\s)href=", "$1xlink:href=");
        return content.getBytes(StandardCharsets.UTF_8);
    }

    private static String requireMatch(String field, String value, Pattern pattern) {
        String normalized = value == null ? "" : value.trim();
        if (!pattern.matcher(normalized).matches()) {
            throw new IllegalArgumentException(field + " is invalid");
        }
        return normalized;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String stripTrailingSlash(String value) {
        String normalized = value == null ? "" : value.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (!normalized.startsWith("https://") && !normalized.startsWith("http://")) {
            throw new IllegalArgumentException("VietQR base URL must use HTTP or HTTPS");
        }
        return normalized;
    }
}
