package com.botshop.wallet;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.MySQLContainer;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Chứng minh uk_wallet_tx_deposit_request_code (V10 + V11) chặn ĐÚNG cái cần chặn và cho phép ĐÚNG
 * cái phải cho phép. Mock không kiểm được điều này, và H2 không hiểu cột sinh của MySQL/TiDB.
 *
 * <p>Bài test quan trọng nhất ở đây là {@code shouldAllowLegitimateDuplicates}: một ràng buộc
 * UNIQUE(reference_code) đặt sai phạm vi sẽ làm hỏng luồng nạp tiền bình thường trên production.
 *
 * <p>Đặt tên {@code *Test} chứ không phải {@code *IT} là có chủ ý: dự án không cấu hình failsafe nên
 * một file {@code *IT} sẽ không bao giờ được chạy ở đâu cả. Test tự bỏ qua khi máy không có Docker,
 * và chạy thật trong CI.
 *
 * <p>MySQL ở đây chỉ kiểm ngữ nghĩa ràng buộc; vẫn phải đối chiếu trên đúng phiên bản TiDB
 * production trước khi deploy.
 */
class DepositRequestCodeConstraintTest {

    private static MySQLContainer<?> mysql;

    @BeforeAll
    static void startDatabase() {
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(),
                "Cần Docker để chạy test ràng buộc trên MySQL thật");
        mysql = new MySQLContainer<>("mysql:8.0");
        mysql.start();
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
    }

    /** Dựng phần schema liên quan rồi áp V10 + V11 y như Flyway sẽ làm trên production. */
    private void createSchema(Statement st) throws SQLException {
        st.execute("DROP TABLE IF EXISTS wallet_transaction");
        st.execute("""
            CREATE TABLE wallet_transaction (
                id BIGINT AUTO_INCREMENT PRIMARY KEY,
                idempotency_key VARCHAR(100) NULL,
                wallet_id BIGINT NOT NULL,
                type VARCHAR(50) NOT NULL,
                amount DECIMAL(19, 2) NOT NULL,
                balance_before DECIMAL(19, 2) NOT NULL,
                balance_after DECIMAL(19, 2) NOT NULL,
                reference_code VARCHAR(100),
                CONSTRAINT uk_wallet_transaction_idempotency UNIQUE (idempotency_key)
            ) ENGINE=InnoDB
            """);
        // V10
        st.execute("""
            ALTER TABLE wallet_transaction
              ADD COLUMN deposit_request_code VARCHAR(100)
              GENERATED ALWAYS AS (CASE WHEN type = 'DEPOSIT_REQUEST' THEN reference_code END) VIRTUAL
            """);
        // V11
        st.execute("""
            ALTER TABLE wallet_transaction
              ADD CONSTRAINT uk_wallet_tx_deposit_request_code UNIQUE (deposit_request_code)
            """);
    }

    private void insert(Statement st, String type, String referenceCode, String idempotencyKey) throws SQLException {
        String ref = referenceCode == null ? "NULL" : "'" + referenceCode + "'";
        String key = idempotencyKey == null ? "NULL" : "'" + idempotencyKey + "'";
        st.execute("INSERT INTO wallet_transaction (wallet_id, type, amount, balance_before, balance_after, reference_code, idempotency_key) "
                + "VALUES (1, '" + type + "', " + BigDecimal.TEN + ", 0, 10, " + ref + ", " + key + ")");
    }

    @Test
    @DisplayName("Chặn hai yêu cầu nạp cùng mã: webhook không thể cộng tiền vào nhầm ví")
    void shouldRejectDuplicateDepositRequestCode() throws SQLException {
        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            createSchema(st);
            insert(st, "DEPOSIT_REQUEST", "NAP_AAAABBBBCCCC", null);

            SQLException ex = assertThrows(SQLIntegrityConstraintViolationException.class,
                    () -> insert(st, "DEPOSIT_REQUEST", "NAP_AAAABBBBCCCC", null));
            assertTrue(ex.getMessage().contains("uk_wallet_tx_deposit_request_code"),
                    "Phải vi phạm đúng constraint mã nạp, thực tế: " + ex.getMessage());
        }
    }

    @Test
    @DisplayName("KHÔNG chặn các trùng lặp hợp lệ — nếu chặn là luồng nạp tiền production đã hỏng")
    void shouldAllowLegitimateDuplicates() throws SQLException {
        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            createSchema(st);

            // 1. Cùng NAP_x nằm ở cả dòng DEPOSIT_REQUEST lẫn dòng DEPOSIT (luồng nạp tiền bình thường)
            insert(st, "DEPOSIT_REQUEST", "NAP_AAAABBBBCCCC", null);
            assertDoesNotThrow(() -> insert(st, "DEPOSIT", "NAP_AAAABBBBCCCC", "SEPAY_DEP_1"));

            // 2. Khách chuyển hai lần cùng mã = hai dòng DEPOSIT hợp lệ, khác mã giao dịch ngân hàng
            assertDoesNotThrow(() -> insert(st, "DEPOSIT", "NAP_AAAABBBBCCCC", "SEPAY_DEP_2"));

            // 3. "REFUND" và "ADMIN_ADJUST" là literal lặp lại nhiều lần
            assertDoesNotThrow(() -> insert(st, "REFUND", "REFUND", "REFUND_ORDER_1"));
            assertDoesNotThrow(() -> insert(st, "REFUND", "REFUND", "REFUND_ORDER_2"));
            assertDoesNotThrow(() -> insert(st, "ADMIN_ADJUST_ADD", "ADMIN_ADJUST", "ADMIN_ADJUST:a"));
            assertDoesNotThrow(() -> insert(st, "ADMIN_ADJUST_SUB", "ADMIN_ADJUST", "ADMIN_ADJUST:b"));

            // 4. reference_code NULL lặp lại (unique index cho phép nhiều NULL)
            assertDoesNotThrow(() -> insert(st, "PURCHASE", null, null));
            assertDoesNotThrow(() -> insert(st, "PURCHASE", null, null));
        }
    }

    @Test
    @DisplayName("V11 fail trên dữ liệu trùng sẵn có, nhưng V10 nguyên vẹn và chạy lại V11 được")
    void v11ShouldFailSafelyAndBeRerunnable() throws SQLException {
        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            st.execute("DROP TABLE IF EXISTS wallet_transaction");
            st.execute("""
                CREATE TABLE wallet_transaction (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    wallet_id BIGINT NOT NULL,
                    type VARCHAR(50) NOT NULL,
                    amount DECIMAL(19, 2) NOT NULL,
                    balance_before DECIMAL(19, 2) NOT NULL,
                    balance_after DECIMAL(19, 2) NOT NULL,
                    reference_code VARCHAR(100)
                ) ENGINE=InnoDB
                """);
            st.execute("INSERT INTO wallet_transaction (wallet_id, type, amount, balance_before, balance_after, reference_code) "
                    + "VALUES (1,'DEPOSIT_REQUEST',10,0,10,'NAP_DUP'), (2,'DEPOSIT_REQUEST',10,0,10,'NAP_DUP')");

            // V10 chạy được kể cả khi dữ liệu đang trùng
            st.execute("""
                ALTER TABLE wallet_transaction
                  ADD COLUMN deposit_request_code VARCHAR(100)
                  GENERATED ALWAYS AS (CASE WHEN type = 'DEPOSIT_REQUEST' THEN reference_code END) VIRTUAL
                """);

            String v11 = "ALTER TABLE wallet_transaction ADD CONSTRAINT uk_wallet_tx_deposit_request_code UNIQUE (deposit_request_code)";
            assertThrows(SQLException.class, () -> st.execute(v11));

            // Quarantine TẤT CẢ dòng trùng (không giữ dòng nào trên mã gốc, không xóa dòng nào)
            st.execute("UPDATE wallet_transaction SET reference_code = CONCAT('NAP_QUARANTINE_', id) "
                    + "WHERE type = 'DEPOSIT_REQUEST' AND reference_code = 'NAP_DUP'");

            assertDoesNotThrow(() -> st.execute(v11));
        }
    }
}
