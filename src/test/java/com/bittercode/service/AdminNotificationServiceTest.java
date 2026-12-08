package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.bittercode.model.AdminNotification;
import com.bittercode.service.impl.AdminNotificationServiceImpl;
import com.bittercode.util.DBUtil;

class AdminNotificationServiceTest {

    private AdminNotificationService notificationService;
    private final List<Long> createdIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        notificationService = new AdminNotificationServiceImpl();
    }

    @AfterEach
    void tearDown() {
        if (createdIds.isEmpty()) {
            return;
        }
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement("DELETE FROM admin_notifications WHERE id = ?")) {
            for (Long id : createdIds) {
                ps.setLong(1, id);
                ps.addBatch();
            }
            ps.executeBatch();
        } catch (Exception ignored) {
        } finally {
            createdIds.clear();
        }
    }

    @Test
    void testCountUnreadIncreasesAndDecreasesCorrectly() throws Exception {
        long baselineUnread = notificationService.countUnread();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String type = "T_CONSIGN_SUBMIT";
        String ref1 = "T_REF_A_" + suffix;
        String ref2 = "T_REF_B_" + suffix;

        insertUnreadNotification(type, ref1, "T_Thong bao 1");
        insertUnreadNotification(type, ref2, "T_Thong bao 2");

        assertEquals(baselineUnread + 2L, notificationService.countUnread());

        List<AdminNotification> recent = notificationService.listRecent(5);
        assertTrue(recent.stream().anyMatch(n -> ref1.equals(n.getRefId()) || ref2.equals(n.getRefId())));

        int updated = notificationService.markReadByRef(type, ref1);
        assertEquals(1, updated);
        assertEquals(baselineUnread + 1L, notificationService.countUnread());
    }

    @Test
    void testMarkReadByRefOnlyMarksMatchingTypeAndRefId() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String typeA = "T_TYPE_A_" + suffix;
        String typeB = "T_TYPE_B_" + suffix;
        String ref1 = "T_ID_1_" + suffix;
        String ref2 = "T_ID_2_" + suffix;

        long idTarget = insertUnreadNotification(typeA, ref1, "T_Target");
        long idDiffRef = insertUnreadNotification(typeA, ref2, "T_DiffRef");
        long idDiffType = insertUnreadNotification(typeB, ref1, "T_DiffType");

        int marked = notificationService.markReadByRef(typeA, ref1);
        assertEquals(1, marked);

        assertTrue(isNotificationRead(idTarget));
        assertTrue(!isNotificationRead(idDiffRef));
        assertTrue(!isNotificationRead(idDiffType));

        // Gọi lại lần 2 không đánh dấu thêm dòng nào
        assertEquals(0, notificationService.markReadByRef(typeA, ref1));
    }

    @Test
    void testListPageNewestFirstUnreadFilterLimitAndOffset() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        long baseTime = System.currentTimeMillis() + 60_000L;
        long id1 = insertNotification("T_PAGE_" + suffix, "T_REF1_" + suffix, "Msg 1", false, new Timestamp(baseTime + 1000L));
        long id2 = insertNotification("T_PAGE_" + suffix, "T_REF2_" + suffix, "Msg 2", false, new Timestamp(baseTime + 2000L));
        long id3 = insertNotification("T_PAGE_" + suffix, "T_REF3_" + suffix, "Msg 3", false, new Timestamp(baseTime + 3000L));
        long id4Read = insertNotification("T_PAGE_" + suffix, "T_REF4_" + suffix, "Msg 4", true, new Timestamp(baseTime + 4000L));

        List<AdminNotification> allTop2 = notificationService.listPage(false, 2, 0);
        List<AdminNotification> allOffset1 = notificationService.listPage(false, 2, 1);
        assertEquals(2, allTop2.size());
        assertEquals(2, allOffset1.size());
        assertEquals(allTop2.get(1).getId(), allOffset1.get(0).getId());

        List<AdminNotification> allScan = notificationService.listPage(false, 200, 0);
        List<Long> testAllIds = new ArrayList<>();
        for (AdminNotification item : allScan) {
            if (("T_PAGE_" + suffix).equals(item.getType())) {
                testAllIds.add(item.getId());
            }
        }
        assertEquals(4, testAllIds.size());
        assertEquals(id4Read, testAllIds.get(0));
        assertEquals(id3, testAllIds.get(1));
        assertEquals(id2, testAllIds.get(2));
        assertEquals(id1, testAllIds.get(3));

        List<AdminNotification> unreadScan = notificationService.listPage(true, 200, 0);
        List<Long> testUnreadIds = new ArrayList<>();
        for (AdminNotification item : unreadScan) {
            if (("T_PAGE_" + suffix).equals(item.getType())) {
                testUnreadIds.add(item.getId());
            }
        }
        assertEquals(3, testUnreadIds.size());
        assertEquals(id3, testUnreadIds.get(0));
        assertEquals(id2, testUnreadIds.get(1));
        assertEquals(id1, testUnreadIds.get(2));
    }

    @Test
    void testMarkReadSingleRowAndIdempotent() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        long idTarget = insertUnreadNotification("T_SINGLE_" + suffix, "T_R1_" + suffix, "Target");
        long idOther = insertUnreadNotification("T_SINGLE_" + suffix, "T_R2_" + suffix, "Other");

        assertTrue(notificationService.markRead(idTarget));
        assertTrue(isNotificationRead(idTarget));
        assertFalse(isNotificationRead(idOther));

        // Gọi lại trên dòng đã đọc: idempotent, không lỗi
        assertTrue(notificationService.markRead(idTarget));
        assertFalse(notificationService.markRead(-999999L));
    }

    @Test
    void testMarkAllReadWithConnectionAndRollbackPreservesRealData() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        long idUnread = insertUnreadNotification("T_ALL_" + suffix, "T_ALLREF_" + suffix, "Unread row");
        long baselineUnread = notificationService.countUnread();
        assertTrue(baselineUnread >= 1L);

        try (Connection txCon = DBUtil.getConnection()) {
            boolean prevAutoCommit = txCon.getAutoCommit();
            txCon.setAutoCommit(false);
            try {
                int updated = notificationService.markAllRead(txCon);
                assertTrue(updated >= 1);

                try (PreparedStatement ps = txCon.prepareStatement("SELECT COUNT(*) FROM admin_notifications WHERE is_read = 0");
                     ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(0L, rs.getLong(1));
                }

                txCon.rollback();
            } finally {
                txCon.setAutoCommit(prevAutoCommit);
            }
        }

        // Sau rollback, dữ liệu thật và dòng test chưa đọc giữ nguyên
        assertEquals(baselineUnread, notificationService.countUnread());
        assertFalse(isNotificationRead(idUnread));
    }

    @Test
    void testCountUnreadConsignmentOnlyCountsConsignmentPrefix() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        long before = notificationService.countUnreadConsignment();

        long idConsignUnread = insertUnreadNotification("CONSIGNMENT_TEST_" + suffix, "T_C1_" + suffix, "Consign unread");
        insertUnreadNotification("T_NONCONSIGN_" + suffix, "T_N1_" + suffix, "Other unread");
        insertNotification("CONSIGNMENT_TEST_READ_" + suffix, "T_C2_" + suffix, "Consign read", true,
                new Timestamp(System.currentTimeMillis()));

        assertEquals(before + 1L, notificationService.countUnreadConsignment());

        assertTrue(notificationService.markRead(idConsignUnread));
        assertEquals(before, notificationService.countUnreadConsignment());
    }

    private long insertUnreadNotification(String type, String refId, String message) throws Exception {
        return insertNotification(type, refId, message, false, null);
    }

    private long insertNotification(String type, String refId, String message, boolean isRead, Timestamp createdAt)
            throws Exception {
        String sql = createdAt != null
                ? "INSERT INTO admin_notifications (type, ref_id, message, is_read, created_at) VALUES (?, ?, ?, ?, ?)"
                : "INSERT INTO admin_notifications (type, ref_id, message, is_read) VALUES (?, ?, ?, ?)";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, type);
            ps.setString(2, refId);
            ps.setString(3, message);
            ps.setBoolean(4, isRead);
            if (createdAt != null) {
                ps.setTimestamp(5, createdAt);
            }
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    long id = keys.getLong(1);
                    createdIds.add(id);
                    return id;
                }
            }
        }
        throw new IllegalStateException("Failed to insert test admin_notifications row");
    }

    private boolean isNotificationRead(long id) throws Exception {
        String sql = "SELECT is_read FROM admin_notifications WHERE id = ?";
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBoolean("is_read");
            }
        }
    }
}
