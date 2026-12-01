package com.botshop.crypto.scanner;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UsdtScannersSecurityTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void bep20ValidateRpcUrlEnforcesAllowlistAndBlocksSsrfIpv4Ipv6Metadata() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> Bep20UsdtScanner.validateRpcUrl("http://bsc-dataseed.binance.org"));
        assertThrows(IllegalArgumentException.class, () -> Bep20UsdtScanner.validateRpcUrl("https://localhost:8545"));
        assertThrows(IllegalArgumentException.class, () -> Bep20UsdtScanner.validateRpcUrl("https://127.0.0.1/rpc"));
        assertThrows(IllegalArgumentException.class, () -> Bep20UsdtScanner.validateRpcUrl("https://169.254.169.254/latest/meta-data"));
        assertThrows(IllegalArgumentException.class, () -> Bep20UsdtScanner.validateRpcUrl("https://evil-attacker.example.com/rpc"));
        assertEquals("https://bsc-rpc.publicnode.com", Bep20UsdtScanner.validateRpcUrl("https://bsc-rpc.publicnode.com"));
        assertEquals("https://rpc.ankr.com/bsc", Bep20UsdtScanner.validateRpcUrl("https://rpc.ankr.com/bsc"));

        assertFalse(Bep20UsdtScanner.isPublicIpAddress(InetAddress.getByName("127.0.0.1")));
        assertFalse(Bep20UsdtScanner.isPublicIpAddress(InetAddress.getByName("169.254.169.254")));
        assertFalse(Bep20UsdtScanner.isPublicIpAddress(InetAddress.getByName("10.0.0.5")));
        assertFalse(Bep20UsdtScanner.isPublicIpAddress(InetAddress.getByName("172.16.5.1")));
        assertFalse(Bep20UsdtScanner.isPublicIpAddress(InetAddress.getByName("192.168.1.1")));
        assertFalse(Bep20UsdtScanner.isPublicIpAddress(InetAddress.getByName("100.64.0.1")));
        assertFalse(Bep20UsdtScanner.isPublicIpAddress(InetAddress.getByName("::1")));
        assertFalse(Bep20UsdtScanner.isPublicIpAddress(InetAddress.getByName("fd00::1")));
        assertFalse(Bep20UsdtScanner.isPublicIpAddress(InetAddress.getByName("fe80::1")));
        assertFalse(Bep20UsdtScanner.isPublicIpAddress(InetAddress.getByAddress(new byte[]{
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xff, (byte) 0xff, (byte) 169, (byte) 254, (byte) 169, (byte) 254
        })));
        assertTrue(Bep20UsdtScanner.isPublicIpAddress(InetAddress.getByName("8.8.8.8")));
    }

    private String readBody(HttpRequest req) {
        if (req.bodyPublisher().isEmpty()) return "";
        List<byte[]> chunks = new ArrayList<>();
        req.bodyPublisher().get().subscribe(new Flow.Subscriber<>() {
            @Override public void onSubscribe(Flow.Subscription s) { s.request(Long.MAX_VALUE); }
            @Override public void onNext(ByteBuffer item) {
                byte[] b = new byte[item.remaining()];
                item.get(b);
                chunks.add(b);
            }
            @Override public void onError(Throwable t) {}
            @Override public void onComplete() {}
        });
        int len = chunks.stream().mapToInt(a -> a.length).sum();
        byte[] all = new byte[len];
        int pos = 0;
        for (byte[] c : chunks) {
            System.arraycopy(c, 0, all, pos, c.length);
            pos += c.length;
        }
        return new String(all);
    }

    @Test
    @SuppressWarnings("unchecked")
    void bep20Enforces15BlockFinalityRealBlockTimestampMultiTransferAndFailover() throws Exception {
        HttpClient mockClient = mock(HttpClient.class);
        long expectedBlockTimeSec = 1_764_000_123L;

        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(inv -> {
            HttpRequest req = inv.getArgument(0);
            HttpResponse<String> resp = mock(HttpResponse.class);

            if (req.uri().toString().contains("rpc.ankr.com")) {
                when(resp.statusCode()).thenReturn(503);
                when(resp.body()).thenReturn("Service Unavailable");
                return resp;
            }

            JsonNode bodyJson = objectMapper.readTree(readBody(req));
            String method = bodyJson.path("method").asText("");
            when(resp.statusCode()).thenReturn(200);

            switch (method) {
                case "eth_blockNumber" -> when(resp.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"0x3e8\"}"); // 1000 -> safe=985
                case "eth_getLogs" -> {
                    String walletTopic = "0x0000000000000000000000009e05a2b41eb01de4da52cca5ac2580af822d0bb8";
                    String amt1Hex = "0x" + new BigDecimal("1.0095").movePointRight(18).toBigIntegerExact().toString(16);
                    String amt2Hex = "0x" + new BigDecimal("2.0042").movePointRight(18).toBigIntegerExact().toString(16);
                    String logsJson = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":["
                            + "{\"address\":\"" + Bep20UsdtScanner.USDT_BEP20_CONTRACT + "\","
                            + "\"topics\":[\"" + Bep20UsdtScanner.TRANSFER_EVENT_TOPIC + "\",\"0x0\",\"" + walletTopic + "\"],"
                            + "\"data\":\"" + amt1Hex + "\",\"transactionHash\":\"0xbatchtx\",\"logIndex\":\"0x1\",\"blockNumber\":\"0x3c0\",\"removed\":false},"
                            + "{\"address\":\"" + Bep20UsdtScanner.USDT_BEP20_CONTRACT + "\","
                            + "\"topics\":[\"" + Bep20UsdtScanner.TRANSFER_EVENT_TOPIC + "\",\"0x0\",\"" + walletTopic + "\"],"
                            + "\"data\":\"" + amt2Hex + "\",\"transactionHash\":\"0xbatchtx\",\"logIndex\":\"0x2\",\"blockNumber\":\"0x3c0\",\"removed\":false},"
                            + "{\"address\":\"" + Bep20UsdtScanner.USDT_BEP20_CONTRACT + "\","
                            + "\"topics\":[\"" + Bep20UsdtScanner.TRANSFER_EVENT_TOPIC + "\",\"0x0\",\"" + walletTopic + "\"],"
                            + "\"data\":\"" + amt1Hex + "\",\"transactionHash\":\"0xtoo_recent\",\"logIndex\":\"0x0\",\"blockNumber\":\"0x3e3\",\"removed\":false},"
                            + "{\"address\":\"" + Bep20UsdtScanner.USDT_BEP20_CONTRACT + "\","
                            + "\"topics\":[\"" + Bep20UsdtScanner.TRANSFER_EVENT_TOPIC + "\",\"0x0\",\"" + walletTopic + "\"],"
                            + "\"data\":\"" + amt1Hex + "\",\"transactionHash\":\"0xrevertedtx\",\"logIndex\":\"0x0\",\"blockNumber\":\"0x3c0\",\"removed\":false}"
                            + "]}";
                    when(resp.body()).thenReturn(logsJson);
                }
                case "eth_getTransactionReceipt" -> {
                    String tx = bodyJson.path("params").get(0).asText("");
                    if ("0xbatchtx".equals(tx)) {
                        when(resp.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"status\":\"0x1\",\"blockNumber\":\"0x3c0\"}}");
                    } else {
                        when(resp.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"status\":\"0x0\",\"blockNumber\":\"0x3c0\"}}");
                    }
                }
                case "eth_getBlockByNumber" -> when(resp.body()).thenReturn(
                        "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"timestamp\":\"0x" + Long.toHexString(expectedBlockTimeSec) + "\"}}");
                default -> when(resp.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":null}");
            }
            return resp;
        });

        Bep20UsdtScanner scanner = new Bep20UsdtScanner(objectMapper, mockClient);
        UsdtPaymentConfig cfg = UsdtPaymentConfig.builder()
                .isEnabled(true)
                .bep20Enabled(true)
                .bep20WalletAddress("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8")
                .bep20RpcUrl("https://rpc.ankr.com/bsc")
                .bep20LastScannedBlock(960L)
                .build();

        Bep20UsdtScanner.Bep20ScanResult result = scanner.scanIncomingTransfers(cfg, null);
        assertEquals(985L, result.lastSafeBlock());
        assertEquals(2, result.transfers().size());
        assertEquals("BEP20:0xbatchtx:1", result.transfers().get(0).txHash());
        assertEquals("0xbatchtx", result.transfers().get(0).rawTxHash());
        assertEquals(Instant.ofEpochSecond(expectedBlockTimeSec), result.transfers().get(0).timestamp());
        assertEquals(960L, result.transfers().get(0).blockNumber());
        assertEquals(0, new BigDecimal("1.0095").compareTo(result.transfers().get(0).amountUsdt()));
        assertEquals("BEP20:0xbatchtx:2", result.transfers().get(1).txHash());
        assertEquals(0, new BigDecimal("2.0042").compareTo(result.transfers().get(1).amountUsdt()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void bep20DoesNotAdvanceCheckpointWhenReceiptThrowsRpcTimeout() throws Exception {
        HttpClient mockClient = mock(HttpClient.class);

        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(inv -> {
            HttpRequest req = inv.getArgument(0);
            JsonNode bodyJson = objectMapper.readTree(readBody(req));
            String method = bodyJson.path("method").asText("");
            if ("eth_getTransactionReceipt".equals(method)) {
                throw new IOException("Simulated RPC timeout during receipt verification");
            }
            HttpResponse<String> resp = mock(HttpResponse.class);
            when(resp.statusCode()).thenReturn(200);
            if ("eth_blockNumber".equals(method)) {
                when(resp.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"0x3e8\"}");
            } else {
                String walletTopic = "0x0000000000000000000000009e05a2b41eb01de4da52cca5ac2580af822d0bb8";
                String amt1Hex = "0x" + new BigDecimal("1.0095").movePointRight(18).toBigIntegerExact().toString(16);
                when(resp.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":[{"
                        + "\"address\":\"" + Bep20UsdtScanner.USDT_BEP20_CONTRACT + "\","
                        + "\"topics\":[\"" + Bep20UsdtScanner.TRANSFER_EVENT_TOPIC + "\",\"0x0\",\"" + walletTopic + "\"],"
                        + "\"data\":\"" + amt1Hex + "\",\"transactionHash\":\"0xtimeouttx\",\"logIndex\":\"0x0\",\"blockNumber\":\"0x3c0\",\"removed\":false}]}");
            }
            return resp;
        });

        Bep20UsdtScanner scanner = new Bep20UsdtScanner(objectMapper, mockClient);
        UsdtPaymentConfig cfg = UsdtPaymentConfig.builder()
                .isEnabled(true)
                .bep20Enabled(true)
                .bep20WalletAddress("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8")
                .bep20RpcUrl("https://bsc-rpc.publicnode.com")
                .bep20LastScannedBlock(960L)
                .build();

        Bep20UsdtScanner.Bep20ScanResult result = scanner.scanIncomingTransfers(cfg, null);
        // CRITICAL: Timeout on receipt verification MUST NOT treat tx as reverted or advance checkpoint!
        assertNull(result.lastSafeBlock());
        assertTrue(result.transfers().isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void bep20PaginatesBoundedBatchAfterLongDowntime() throws Exception {
        HttpClient mockClient = mock(HttpClient.class);
        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(inv -> {
            JsonNode bodyJson = objectMapper.readTree(readBody(inv.getArgument(0)));
            String method = bodyJson.path("method").asText("");
            HttpResponse<String> resp = mock(HttpResponse.class);
            when(resp.statusCode()).thenReturn(200);
            if ("eth_blockNumber".equals(method)) {
                // latest = 5000, safe = 4985, checkpoint = 100 -> start = 95, max 450 blocks => cycleEnd = 544
                when(resp.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"0x1388\"}");
            } else {
                when(resp.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":[]}");
            }
            return resp;
        });

        Bep20UsdtScanner scanner = new Bep20UsdtScanner(objectMapper, mockClient);
        UsdtPaymentConfig cfg = UsdtPaymentConfig.builder()
                .isEnabled(true)
                .bep20Enabled(true)
                .bep20WalletAddress("0x9E05A2b41Eb01dE4dA52cCa5Ac2580af822d0BB8")
                .bep20RpcUrl("https://bsc-rpc.publicnode.com")
                .bep20LastScannedBlock(100L)
                .build();

        Bep20UsdtScanner.Bep20ScanResult res = scanner.scanIncomingTransfers(cfg, null);
        // start = 100 - 5 = 95; cycleEnd = 95 + 450 - 1 = 544 (< safe 4985)
        assertEquals(544L, res.lastSafeBlock());
    }

    @Test
    @SuppressWarnings("unchecked")
    void trc20RejectsFakeContractFollowsPaginationAndPreservesMultiTransferEvents() throws Exception {
        HttpClient mockClient = mock(HttpClient.class);
        AtomicInteger call = new AtomicInteger(0);
        long nowMs = System.currentTimeMillis();

        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(inv -> {
            HttpResponse<String> resp = mock(HttpResponse.class);
            when(resp.statusCode()).thenReturn(200);
            if (call.incrementAndGet() == 1) {
                when(resp.body()).thenReturn("{\"success\":true,\"meta\":{\"links\":{\"next\":\"https://api.trongrid.io/v1/accounts/TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE/transactions/trc20?fingerprint=page2\"}},\"data\":["
                        + "{\"transaction_id\":\"valid_tron_tx\",\"event_index\":2,\"to\":\"TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE\","
                        + "\"value\":\"3001200\",\"type\":\"Transfer\",\"block_timestamp\":" + nowMs + ","
                        + "\"token_info\":{\"address\":\"" + Trc20UsdtScanner.USDT_TRC20_CONTRACT + "\",\"decimals\":6}},"
                        + "{\"transaction_id\":\"fake_contract_tx\",\"to\":\"TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE\","
                        + "\"value\":\"5009500\",\"type\":\"Transfer\",\"block_timestamp\":" + nowMs + ","
                        + "\"token_info\":{\"address\":\"TFakeContract111111111111111111111\",\"decimals\":6}}"
                        + "]}");
            } else {
                when(resp.body()).thenReturn("{\"success\":true,\"data\":["
                        + "{\"transaction_id\":\"valid_tron_tx\",\"event_index\":1,\"to\":\"TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE\","
                        + "\"value\":\"5009500\",\"type\":\"Transfer\",\"block_timestamp\":" + (nowMs - 1000) + ","
                        + "\"token_info\":{\"address\":\"" + Trc20UsdtScanner.USDT_TRC20_CONTRACT + "\",\"decimals\":6}}"
                        + "]}");
            }
            return resp;
        });

        Trc20UsdtScanner scanner = new Trc20UsdtScanner(objectMapper, mockClient);
        UsdtPaymentConfig cfg = UsdtPaymentConfig.builder()
                .isEnabled(true)
                .trc20Enabled(true)
                .trc20WalletAddress("TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE")
                .build();

        List<IncomingUsdtTx> txs = scanner.fetchIncomingTransfers(cfg);
        assertEquals(2, txs.size());
        assertEquals("TRC20:valid_tron_tx:1", txs.get(0).txHash());
        assertEquals("TRC20:valid_tron_tx:2", txs.get(1).txHash());
    }

    @Test
    void binanceEnforcesReadOnlyAndProductionIpWhitelist() throws Exception {
        var unsafeWithdraw = objectMapper.readTree("{\"enableReading\":true,\"enableWithdrawals\":true,\"ipRestrict\":true}");
        assertThrows(IllegalStateException.class, () -> BinancePayScanner.assertReadOnlyPermissions(unsafeWithdraw, true));

        var noIpRestrict = objectMapper.readTree("{\"enableReading\":true,\"enableWithdrawals\":false,\"ipRestrict\":false}");
        assertThrows(IllegalStateException.class, () -> BinancePayScanner.assertReadOnlyPermissions(noIpRestrict, true));
        assertDoesNotThrow(() -> BinancePayScanner.assertReadOnlyPermissions(noIpRestrict, false));

        var prodSafe = objectMapper.readTree("{\"enableReading\":true,\"enableWithdrawals\":false,\"enableSpotAndMarginTrading\":false,\"ipRestrict\":true}");
        assertDoesNotThrow(() -> BinancePayScanner.assertReadOnlyPermissions(prodSafe, true));
        assertTrue(BinancePayScanner.resolveRequireIpWhitelist("prod", ""));
        assertFalse(BinancePayScanner.resolveRequireIpWhitelist("dev", ""));
    }
}
