package com.botshop.crypto.scanner;

import com.botshop.crypto.entity.UsdtPaymentConfig;
import com.botshop.crypto.model.IncomingUsdtTx;
import com.botshop.crypto.model.UsdtNetwork;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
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
        assertEquals("https://bsc-dataseed.binance.org", Bep20UsdtScanner.validateRpcUrl("https://bsc-dataseed.binance.org"));
        assertEquals("https://rpc.ankr.com/bsc", Bep20UsdtScanner.validateRpcUrl("https://rpc.ankr.com/bsc"));

        // Verify IPv4 & IPv6 private/loopback/metadata/IPv4-mapped checks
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

    @Test
    @SuppressWarnings("unchecked")
    void bep20Enforces15BlockFinalityMultiTransferLogIndexAndFailover() throws Exception {
        HttpClient mockClient = mock(HttpClient.class);
        AtomicInteger callCount = new AtomicInteger(0);

        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(inv -> {
            HttpRequest req = inv.getArgument(0);
            int idx = callCount.incrementAndGet();
            HttpResponse<String> resp = mock(HttpResponse.class);

            // Fail all 3 attempts on primary ankr RPC, then failover to binance.org
            if (req.uri().toString().contains("rpc.ankr.com")) {
                when(resp.statusCode()).thenReturn(503);
                when(resp.body()).thenReturn("Service Unavailable");
                return resp;
            }

            when(resp.statusCode()).thenReturn(200);
            if (idx == 4) {
                // eth_blockNumber -> 1000 (0x3e8), so safeToBlock = 1000 - 15 = 985 (0x3d9)
                when(resp.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":\"0x3e8\"}");
            } else if (idx == 5) {
                // Chunk 1 (blocks 735..934): 2 multi-transfer events in SAME txHash + 1 reverted + 1 unconfirmed (block 995 > 985)
                String walletTopic = "0x0000000000000000000000009e05a2b41eb01de4da52cca5ac2580af822d0bb8";
                String amt1Hex = "0x" + new BigDecimal("1.0095").movePointRight(18).toBigIntegerExact().toString(16);
                String amt2Hex = "0x" + new BigDecimal("2.0042").movePointRight(18).toBigIntegerExact().toString(16);
                String logsJson = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":["
                        + "{\"address\":\"" + Bep20UsdtScanner.USDT_BEP20_CONTRACT + "\","
                        + "\"topics\":[\"" + Bep20UsdtScanner.TRANSFER_EVENT_TOPIC + "\",\"0x0\",\"" + walletTopic + "\"],"
                        + "\"data\":\"" + amt1Hex + "\",\"transactionHash\":\"0xbatchtx\",\"logIndex\":\"0x1\",\"blockNumber\":\"0x384\",\"removed\":false},"
                        + "{\"address\":\"" + Bep20UsdtScanner.USDT_BEP20_CONTRACT + "\","
                        + "\"topics\":[\"" + Bep20UsdtScanner.TRANSFER_EVENT_TOPIC + "\",\"0x0\",\"" + walletTopic + "\"],"
                        + "\"data\":\"" + amt2Hex + "\",\"transactionHash\":\"0xbatchtx\",\"logIndex\":\"0x2\",\"blockNumber\":\"0x384\",\"removed\":false},"
                        + "{\"address\":\"" + Bep20UsdtScanner.USDT_BEP20_CONTRACT + "\","
                        + "\"topics\":[\"" + Bep20UsdtScanner.TRANSFER_EVENT_TOPIC + "\",\"0x0\",\"" + walletTopic + "\"],"
                        + "\"data\":\"" + amt1Hex + "\",\"transactionHash\":\"0xtoo_recent\",\"logIndex\":\"0x0\",\"blockNumber\":\"0x3e3\",\"removed\":false},"
                        + "{\"address\":\"" + Bep20UsdtScanner.USDT_BEP20_CONTRACT + "\","
                        + "\"topics\":[\"" + Bep20UsdtScanner.TRANSFER_EVENT_TOPIC + "\",\"0x0\",\"" + walletTopic + "\"],"
                        + "\"data\":\"" + amt1Hex + "\",\"transactionHash\":\"0xrevertedtx\",\"logIndex\":\"0x0\",\"blockNumber\":\"0x384\",\"removed\":false}"
                        + "]}";
                when(resp.body()).thenReturn(logsJson);
            } else if (idx == 6) {
                // receipt for 0xbatchtx -> 0x1 at block 0x384 (900 <= 985)
                when(resp.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"status\":\"0x1\",\"blockNumber\":\"0x384\"}}");
            } else if (idx == 7) {
                // receipt for 0xrevertedtx -> 0x0
                when(resp.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"status\":\"0x0\",\"blockNumber\":\"0x384\"}}");
            } else {
                // Chunk 2 (blocks 935..985): empty
                when(resp.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":[]}");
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
        assertEquals(0, new BigDecimal("1.0095").compareTo(result.transfers().get(0).amountUsdt()));
        assertEquals("BEP20:0xbatchtx:2", result.transfers().get(1).txHash());
        assertEquals(0, new BigDecimal("2.0042").compareTo(result.transfers().get(1).amountUsdt()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void trc20RejectsFakeContractAndPreservesMultiTransferEvents() throws Exception {
        HttpClient mockClient = mock(HttpClient.class);
        HttpResponse<String> resp = mock(HttpResponse.class);
        long nowMs = System.currentTimeMillis();
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn("{\"success\":true,\"data\":["
                + "{\"transaction_id\":\"valid_tron_tx\",\"event_index\":1,\"to\":\"TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE\","
                + "\"value\":\"5009500\",\"type\":\"Transfer\",\"block_timestamp\":" + nowMs + ","
                + "\"token_info\":{\"address\":\"" + Trc20UsdtScanner.USDT_TRC20_CONTRACT + "\",\"decimals\":6}},"
                + "{\"transaction_id\":\"valid_tron_tx\",\"event_index\":2,\"to\":\"TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE\","
                + "\"value\":\"3001200\",\"type\":\"Transfer\",\"block_timestamp\":" + nowMs + ","
                + "\"token_info\":{\"address\":\"" + Trc20UsdtScanner.USDT_TRC20_CONTRACT + "\",\"decimals\":6}},"
                + "{\"transaction_id\":\"fake_contract_tx\",\"to\":\"TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE\","
                + "\"value\":\"5009500\",\"type\":\"Transfer\",\"block_timestamp\":" + nowMs + ","
                + "\"token_info\":{\"address\":\"TFakeContract111111111111111111111\",\"decimals\":6}}"
                + "]}");
        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);

        Trc20UsdtScanner scanner = new Trc20UsdtScanner(objectMapper, mockClient);
        UsdtPaymentConfig cfg = UsdtPaymentConfig.builder()
                .isEnabled(true)
                .trc20Enabled(true)
                .trc20WalletAddress("TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE")
                .build();

        List<IncomingUsdtTx> txs = scanner.fetchIncomingTransfers(cfg);
        assertEquals(2, txs.size());
        assertTrue(txs.stream().anyMatch(t -> "TRC20:valid_tron_tx:1".equals(t.txHash())));
        assertTrue(txs.stream().anyMatch(t -> "TRC20:valid_tron_tx:2".equals(t.txHash())));
    }

    @Test
    void binanceEnforcesReadOnlyAndProductionIpWhitelist() throws Exception {
        var unsafeWithdraw = objectMapper.readTree("{\"enableReading\":true,\"enableWithdrawals\":true,\"ipRestrict\":true}");
        assertThrows(IllegalStateException.class, () -> BinancePayScanner.assertReadOnlyPermissions(unsafeWithdraw, true));

        var noIpRestrict = objectMapper.readTree("{\"enableReading\":true,\"enableWithdrawals\":false,\"ipRestrict\":false}");
        // In production (enforceIpWhitelist = true) -> MUST REJECT!
        assertThrows(IllegalStateException.class, () -> BinancePayScanner.assertReadOnlyPermissions(noIpRestrict, true));
        // In dev (enforceIpWhitelist = false) -> allowed
        assertDoesNotThrow(() -> BinancePayScanner.assertReadOnlyPermissions(noIpRestrict, false));

        var prodSafe = objectMapper.readTree("{\"enableReading\":true,\"enableWithdrawals\":false,\"enableSpotAndMarginTrading\":false,\"ipRestrict\":true}");
        assertDoesNotThrow(() -> BinancePayScanner.assertReadOnlyPermissions(prodSafe, true));
        assertTrue(BinancePayScanner.resolveRequireIpWhitelist("prod", ""));
        assertFalse(BinancePayScanner.resolveRequireIpWhitelist("dev", ""));
    }
}
