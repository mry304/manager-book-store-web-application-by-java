package com.bittercode.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.model.BookshelfItem;
import com.bittercode.model.ReadingGoal;
import com.bittercode.model.ReadingStatus;
import com.bittercode.model.StoreException;
import com.bittercode.model.VirtualShelf;
import com.bittercode.service.AssistantApiHandler.ApiResponse;
import com.bittercode.service.AssistantApiHandler.BodyTooLargeException;
import com.bittercode.service.BookshelfService.BookshelfSnapshot;
import com.bittercode.service.BookshelfService.GoalSnapshot;
import com.bittercode.service.BookshelfService.ProgressUpdateResult;
import com.bittercode.service.impl.BookshelfServiceImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Kiểm thử thuần (KHÔNG DB, KHÔNG gọi mạng) cho Giai đoạn 2 — Tủ sách ảo & Thử thách đọc:
 * - Phân quyền CUSTOMER / chặn SELLER & khách vãng lai (403), kiểm tra CSRF (403)
 * - Giới hạn body 16 KB (413), kiểm tra Content-Type (415), JSON/action không hợp lệ (400)
 * - Validation tên kệ, tông gỗ, giới hạn 12 kệ, trùng tên (409), IDOR (404)
 * - Suy ra ReadingStatus từ progressPercent (0 / 1..99 / 100)
 * - Logic justFinished, goalReached, khởi tạo /init kèm imageUrl & isConsigned & sách INACTIVE
 * - Rate limit theo user (429 + Retry-After)
 */
class BookshelfEndpointPureTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String JSON_CT = "application/json; charset=UTF-8";

    @Test
    @DisplayName("Phân quyền: chỉ CUSTOMER được phép; khách vãng lai và SELLER bị chặn 403")
    void testAuthorizationAndCsrfChecks() {
        assertNull(BookshelfApiHandler.checkCustomerAuthorization(true, false, "alice"));

        ApiResponse guest = BookshelfApiHandler.checkCustomerAuthorization(false, false, null);
        assertNotNull(guest);
        assertEquals(403, guest.getStatusCode());
        assertEquals(1, guest.getBody().get("error"));
        assertEquals("Access denied", guest.getBody().get("message"));

        ApiResponse sellerOnly = BookshelfApiHandler.checkCustomerAuthorization(false, true, null);
        assertNotNull(sellerOnly);
        assertEquals(403, sellerOnly.getStatusCode());

        ApiResponse dualRole = BookshelfApiHandler.checkCustomerAuthorization(true, true, "alice");
        assertNotNull(dualRole);
        assertEquals(403, dualRole.getStatusCode());

        ApiResponse blankUser = BookshelfApiHandler.checkCustomerAuthorization(true, false, "   ");
        assertNotNull(blankUser);
        assertEquals(403, blankUser.getStatusCode());

        assertNull(BookshelfApiHandler.checkCsrfValidation(true));
        ApiResponse badCsrf = BookshelfApiHandler.checkCsrfValidation(false);
        assertNotNull(badCsrf);
        assertEquals(403, badCsrf.getStatusCode());
        assertEquals(1, badCsrf.getBody().get("error"));
    }

    @Test
    @DisplayName("Giới hạn body 16 KB: 16384 byte hợp lệ, 16385 byte ném BodyTooLargeException")
    void testBodyLimit16Kb() throws Exception {
        byte[] exact = new byte[BookshelfApiHandler.MAX_REQUEST_BODY_BYTES];
        Arrays.fill(exact, (byte) 'a');
        String readOk = AssistantApiHandler.readLimitedBody(
                new ByteArrayInputStream(exact), BookshelfApiHandler.MAX_REQUEST_BODY_BYTES);
        assertEquals(BookshelfApiHandler.MAX_REQUEST_BODY_BYTES, readOk.length());

        byte[] over = new byte[BookshelfApiHandler.MAX_REQUEST_BODY_BYTES + 1];
        Arrays.fill(over, (byte) 'a');
        assertThrows(BodyTooLargeException.class, () -> AssistantApiHandler.readLimitedBody(
                new ByteArrayInputStream(over), BookshelfApiHandler.MAX_REQUEST_BODY_BYTES));
    }

    @Test
    @DisplayName("Suy ra ReadingStatus thuần từ progressPercent (0 / 1..99 / 100)")
    void testReadingStatusDerivation() {
        assertEquals(ReadingStatus.NOT_STARTED, ReadingStatus.fromProgress(0));
        assertEquals(ReadingStatus.READING, ReadingStatus.fromProgress(1));
        assertEquals(ReadingStatus.READING, ReadingStatus.fromProgress(50));
        assertEquals(ReadingStatus.READING, ReadingStatus.fromProgress(99));
        assertEquals(ReadingStatus.FINISHED, ReadingStatus.fromProgress(100));
    }

    @Test
    @DisplayName("Validate tên kệ (cắt trắng, bỏ ký tự điều khiển, 1..60) và woodTheme")
    void testShelfNameAndWoodThemeValidation() throws Exception {
        assertEquals("Sách hay", BookshelfServiceImpl.validateAndNormalizeShelfName("  Sách\u0000\t hay\n "));

        StoreException empty = assertThrows(StoreException.class,
                () -> BookshelfServiceImpl.validateAndNormalizeShelfName(" \r\n\t "));
        assertEquals(400, empty.getStatusCode());

        String sixtyOne = "a".repeat(61);
        StoreException tooLong = assertThrows(StoreException.class,
                () -> BookshelfServiceImpl.validateAndNormalizeShelfName(sixtyOne));
        assertEquals(400, tooLong.getStatusCode());

        assertEquals("oak", BookshelfServiceImpl.validateAndNormalizeWoodTheme("OAK", false));
        assertEquals("espresso", BookshelfServiceImpl.validateAndNormalizeWoodTheme(" espresso ", false));
        assertNull(BookshelfServiceImpl.validateAndNormalizeWoodTheme(null, true));

        StoreException badTheme = assertThrows(StoreException.class,
                () -> BookshelfServiceImpl.validateAndNormalizeWoodTheme("pine", false));
        assertEquals(400, badTheme.getStatusCode());
    }

    @Test
    @DisplayName("GET /api/bookshelf/init trả cấu trúc JSON chuẩn, resolve imageUrl, isConsigned và giữ sách INACTIVE")
    void testHandleInitSnapshotAndSerialization() throws Exception {
        StubBookshelfService stub = new StubBookshelfService();
        VirtualShelf shelf = stub.seedShelf("alice", "Yêu thích", "walnut");
        stub.seedBook("alice", "BOOK-001", "Đắc Nhân Tâm", "Dale Carnegie",
                "consignment-images/cover1.jpg", "ACTIVE", shelf.getId(), 0, 100,
                LocalDateTime.of(2026, 2, 1, 9, 0), LocalDateTime.of(2026, 2, 10, 20, 30));
        stub.seedBook("alice", "UB-42", "Nhà Giả Kim (Cũ)", "Paulo Coelho",
                "https://cdn.example.com/alchemist.jpg", "INACTIVE", null, 0, 45,
                LocalDateTime.of(2026, 3, 5, 8, 15), null);
        stub.seedBook("alice", "BOOK-003", "Clean Code", "Robert C. Martin",
                null, "ACTIVE", null, 1, 0, null, null);
        stub.seedGoal("alice", 2026, 10);

        BookshelfApiHandler handler = new BookshelfApiHandler(stub, 120, fixedClock("2026-06-01T10:00:00Z"));
        ApiResponse res = handler.handleInit("alice", "csrf-token-123", "/onlinebookstore");

        assertEquals(200, res.getStatusCode());
        JsonNode json = MAPPER.readTree(AssistantApiHandler.toJson(res.getBody()));

        assertEquals("csrf-token-123", json.get("csrfToken").asText());
        assertEquals(1, json.get("shelves").size());
        assertEquals("Yêu thích", json.get("shelves").get(0).get("name").asText());
        assertEquals("walnut", json.get("shelves").get(0).get("woodTheme").asText());

        JsonNode shelfBook = json.get("shelves").get(0).get("books").get(0);
        assertEquals("BOOK-001", shelfBook.get("barcode").asText());
        assertEquals("/onlinebookstore/consignment-images/cover1.jpg", shelfBook.get("imageUrl").asText());
        assertFalse(shelfBook.get("isConsigned").asBoolean());
        assertEquals("FINISHED", shelfBook.get("status").asText());
        assertEquals("2026-02-10T20:30:00+07:00", shelfBook.get("finishedAt").asText());

        assertEquals(2, json.get("warehouse").size());
        JsonNode usedInactiveBook = json.get("warehouse").get(0);
        assertEquals("UB-42", usedInactiveBook.get("barcode").asText());
        assertTrue(usedInactiveBook.get("isConsigned").asBoolean());
        assertEquals("https://cdn.example.com/alchemist.jpg", usedInactiveBook.get("imageUrl").asText());
        assertEquals("READING", usedInactiveBook.get("status").asText());
        assertTrue(usedInactiveBook.get("shelfId").isNull());

        JsonNode notStartedBook = json.get("warehouse").get(1);
        assertEquals("NOT_STARTED", notStartedBook.get("status").asText());
        assertEquals("", notStartedBook.get("imageUrl").asText());

        assertEquals(3, json.get("summary").get("totalBooks").asInt());
        assertEquals(1, json.get("summary").get("finishedBooks").asInt());
        assertEquals(1, json.get("summary").get("readingBooks").asInt());
        assertEquals(1, json.get("summary").get("notStartedBooks").asInt());

        assertEquals(2026, json.get("goal").get("year").asInt());
        assertEquals(10, json.get("goal").get("targetBooks").asInt());
        assertEquals(1, json.get("goal").get("completedBooks").asInt());
        assertFalse(json.get("goal").get("reached").asBoolean());
    }

    @Test
    @DisplayName("POST /api/bookshelf/shelves: lỗi 415, 400, 409 trùng tên, 404 IDOR và CRUD hợp lệ")
    void testHandleShelvesValidationConflictAndIdor() {
        StubBookshelfService stub = new StubBookshelfService();
        VirtualShelf bobShelf = stub.seedShelf("bob", "Kệ của Bob", "oak");
        BookshelfApiHandler handler = new BookshelfApiHandler(stub, 120, fixedClock("2026-06-01T10:00:00Z"));

        // 415 Content-Type sai
        assertEquals(415, handler.handleShelves("alice", "text/plain", "{\"action\":\"create\"}", "").getStatusCode());
        // 400 JSON hỏng / thiếu action / action lạ
        assertEquals(400, handler.handleShelves("alice", JSON_CT, "{bad json", "").getStatusCode());
        assertEquals(400, handler.handleShelves("alice", JSON_CT, "{}", "").getStatusCode());
        assertEquals(400, handler.handleShelves("alice", JSON_CT, "{\"action\":\"drop\"}", "").getStatusCode());
        // 400 woodTheme không nằm trong danh sách cho phép
        assertEquals(400, handler.handleShelves("alice", JSON_CT,
                "{\"action\":\"create\",\"name\":\"Kệ 1\",\"woodTheme\":\"bamboo\"}", "").getStatusCode());

        // Tạo kệ hợp lệ
        ApiResponse created = handler.handleShelves("alice", JSON_CT,
                "{\"action\":\"create\",\"name\":\"  Văn học  \",\"woodTheme\":\"mahogany\"}", "");
        assertEquals(200, created.getStatusCode());

        // 409 trùng tên kệ (không phân biệt hoa thường)
        ApiResponse dup = handler.handleShelves("alice", JSON_CT,
                "{\"action\":\"create\",\"name\":\"văn học\"}", "");
        assertEquals(409, dup.getStatusCode());
        assertEquals("Bạn đã có một kệ tên tương tự", dup.getBody().get("message"));

        // 404 IDOR: alice không thể sửa/đổi theme/xóa/reorder kệ của bob
        assertEquals(404, handler.handleShelves("alice", JSON_CT,
                "{\"action\":\"rename\",\"shelfId\":" + bobShelf.getId() + ",\"name\":\"Hack\"}", "").getStatusCode());
        assertEquals(404, handler.handleShelves("alice", JSON_CT,
                "{\"action\":\"set_theme\",\"shelfId\":" + bobShelf.getId() + ",\"woodTheme\":\"oak\"}", "").getStatusCode());
        assertEquals(404, handler.handleShelves("alice", JSON_CT,
                "{\"action\":\"delete\",\"shelfId\":" + bobShelf.getId() + "}", "").getStatusCode());
        assertEquals(404, handler.handleShelves("alice", JSON_CT,
                "{\"action\":\"reorder\",\"shelfIds\":[" + bobShelf.getId() + "]}", "").getStatusCode());
    }

    @Test
    @DisplayName("POST /api/bookshelf/items: chống IDOR (404), validate đầu vào (400) và move/reorder hợp lệ")
    void testHandleItemsValidationAndIdor() {
        StubBookshelfService stub = new StubBookshelfService();
        VirtualShelf aliceShelf = stub.seedShelf("alice", "Kệ A", "oak");
        VirtualShelf bobShelf = stub.seedShelf("bob", "Kệ Bob", "walnut");
        stub.seedBook("alice", "B1", "Sách 1", "TG 1", null, "ACTIVE", null, 0, 0, null, null);
        stub.seedBook("bob", "B-BOB", "Sách Bob", "TG B", null, "ACTIVE", bobShelf.getId(), 0, 0, null, null);

        BookshelfApiHandler handler = new BookshelfApiHandler(stub, 120, fixedClock("2026-06-01T10:00:00Z"));

        // 400 đầu vào sai
        assertEquals(400, handler.handleItems("alice", JSON_CT,
                "{\"action\":\"move\",\"barcode\":\"\",\"targetShelfId\":1}", "").getStatusCode());
        assertEquals(400, handler.handleItems("alice", JSON_CT,
                "{\"action\":\"move\",\"barcode\":\"B1\",\"targetPosition\":-1}", "").getStatusCode());
        assertEquals(400, handler.handleItems("alice", JSON_CT,
                "{\"action\":\"reorder\",\"shelfId\":null,\"barcodes\":[]}", "").getStatusCode());

        // 404 IDOR: alice move sách của bob hoặc move sách của mình sang kệ của bob
        assertEquals(404, handler.handleItems("alice", JSON_CT,
                "{\"action\":\"move\",\"barcode\":\"B-BOB\",\"targetShelfId\":" + aliceShelf.getId() + "}", "").getStatusCode());
        assertEquals(404, handler.handleItems("alice", JSON_CT,
                "{\"action\":\"move\",\"barcode\":\"B1\",\"targetShelfId\":" + bobShelf.getId() + "}", "").getStatusCode());
        assertEquals(404, handler.handleItems("alice", JSON_CT,
                "{\"action\":\"reorder\",\"shelfId\":" + bobShelf.getId() + ",\"barcodes\":[\"B1\"]}", "").getStatusCode());

        // Move hợp lệ
        ApiResponse moved = handler.handleItems("alice", JSON_CT,
                "{\"action\":\"move\",\"barcode\":\"B1\",\"targetShelfId\":" + aliceShelf.getId() + ",\"targetPosition\":0}", "");
        assertEquals(200, moved.getStatusCode());
    }

    @Test
    @DisplayName("POST /api/bookshelf/progress: validate percent 0..100, justFinished và goalReached lần đầu")
    void testHandleProgressJustFinishedAndGoalReached() throws Exception {
        StubBookshelfService stub = new StubBookshelfService();
        stub.seedBook("alice", "B1", "Sách 1", "TG 1", null, "ACTIVE", null, 0, 0, null, null);
        stub.seedBook("alice", "B2", "Sách 2", "TG 2", null, "ACTIVE", null, 1, 0, null, null);
        stub.seedGoal("alice", 2026, 1);

        BookshelfApiHandler handler = new BookshelfApiHandler(stub, 120, fixedClock("2026-06-01T10:00:00Z"));

        // 400 giá trị percent không hợp lệ
        assertEquals(400, handler.handleProgress("alice", JSON_CT,
                "{\"action\":\"update\",\"barcode\":\"B1\",\"percent\":-1}", "").getStatusCode());
        assertEquals(400, handler.handleProgress("alice", JSON_CT,
                "{\"action\":\"update\",\"barcode\":\"B1\",\"percent\":101}", "").getStatusCode());
        assertEquals(400, handler.handleProgress("alice", JSON_CT,
                "{\"action\":\"update\",\"barcode\":\"B1\",\"percent\":50.5}", "").getStatusCode());
        assertEquals(400, handler.handleProgress("alice", JSON_CT,
                "{\"action\":\"update\",\"barcode\":\"B1\",\"percent\":\"50\"}", "").getStatusCode());
        assertEquals(400, handler.handleProgress("alice", JSON_CT,
                "{\"action\":\"wrong\",\"barcode\":\"B1\",\"percent\":50}", "").getStatusCode());

        // 404 sách không thuộc sở hữu
        assertEquals(404, handler.handleProgress("alice", JSON_CT,
                "{\"action\":\"update\",\"barcode\":\"UNKNOWN\",\"percent\":50}", "").getStatusCode());

        // 0 -> 50: READING, justFinished=false, goalReached=false
        ApiResponse r50 = handler.handleProgress("alice", JSON_CT,
                "{\"action\":\"update\",\"barcode\":\"B1\",\"percent\":50}", "");
        assertEquals(200, r50.getStatusCode());
        JsonNode j50 = MAPPER.readTree(AssistantApiHandler.toJson(r50.getBody()));
        assertEquals("READING", j50.get("item").get("status").asText());
        assertFalse(j50.get("justFinished").asBoolean());
        assertFalse(j50.get("goalReached").asBoolean());

        // 50 -> 100 (target=1): FINISHED, justFinished=true, goalReached=true (đạt lần đầu!)
        ApiResponse r100 = handler.handleProgress("alice", JSON_CT,
                "{\"action\":\"update\",\"barcode\":\"B1\",\"percent\":100}", "");
        assertEquals(200, r100.getStatusCode());
        JsonNode j100 = MAPPER.readTree(AssistantApiHandler.toJson(r100.getBody()));
        assertEquals("FINISHED", j100.get("item").get("status").asText());
        assertTrue(j100.get("justFinished").asBoolean());
        assertTrue(j100.get("goalReached").asBoolean());
        assertEquals(1, j100.get("goal").get("completedBooks").asInt());

        // 100 -> 100 lặp lại: justFinished=false, goalReached=false
        ApiResponse r100Again = handler.handleProgress("alice", JSON_CT,
                "{\"action\":\"update\",\"barcode\":\"B1\",\"percent\":100}", "");
        JsonNode j100Again = MAPPER.readTree(AssistantApiHandler.toJson(r100Again.getBody()));
        assertFalse(j100Again.get("justFinished").asBoolean());
        assertFalse(j100Again.get("goalReached").asBoolean());

        // Hoàn thành cuốn thứ 2 khi mục tiêu đã đạt từ trước -> justFinished=true nhưng goalReached=false
        ApiResponse rB2 = handler.handleProgress("alice", JSON_CT,
                "{\"action\":\"update\",\"barcode\":\"B2\",\"percent\":100}", "");
        JsonNode jB2 = MAPPER.readTree(AssistantApiHandler.toJson(rB2.getBody()));
        assertTrue(jB2.get("justFinished").asBoolean());
        assertFalse(jB2.get("goalReached").asBoolean());
        assertEquals(2, jB2.get("goal").get("completedBooks").asInt());
    }

    @Test
    @DisplayName("POST /api/bookshelf/goals: validate 1..200, set và delete (404 khi chưa có)")
    void testHandleGoals() throws Exception {
        StubBookshelfService stub = new StubBookshelfService();
        BookshelfApiHandler handler = new BookshelfApiHandler(stub, 120, fixedClock("2026-06-01T10:00:00Z"));

        assertEquals(400, handler.handleGoals("alice", JSON_CT,
                "{\"action\":\"set\",\"targetBooks\":0}").getStatusCode());
        assertEquals(400, handler.handleGoals("alice", JSON_CT,
                "{\"action\":\"set\",\"targetBooks\":201}").getStatusCode());
        assertEquals(400, handler.handleGoals("alice", JSON_CT,
                "{\"action\":\"set\",\"targetBooks\":12.5}").getStatusCode());

        // Xóa khi chưa đặt mục tiêu -> 404
        assertEquals(404, handler.handleGoals("alice", JSON_CT,
                "{\"action\":\"delete\"}").getStatusCode());

        // Đặt mục tiêu hợp lệ
        ApiResponse setRes = handler.handleGoals("alice", JSON_CT,
                "{\"action\":\"set\",\"targetBooks\":24}");
        assertEquals(200, setRes.getStatusCode());
        JsonNode setJson = MAPPER.readTree(AssistantApiHandler.toJson(setRes.getBody()));
        assertEquals(24, setJson.get("goal").get("targetBooks").asInt());

        // Xóa mục tiêu vừa tạo -> 200
        ApiResponse delRes = handler.handleGoals("alice", JSON_CT,
                "{\"action\":\"delete\"}");
        assertEquals(200, delRes.getStatusCode());
        JsonNode delJson = MAPPER.readTree(AssistantApiHandler.toJson(delRes.getBody()));
        assertTrue(delJson.get("deleted").asBoolean());
        assertTrue(delJson.get("goal").get("targetBooks").isNull());
    }

    @Test
    @DisplayName("Giới hạn tần suất (429 + Retry-After) theo từng user và mở lại sau 60 giây")
    void testPerUserRateLimitWithRetryAfter() {
        StubBookshelfService stub = new StubBookshelfService();
        MutableClock clock = new MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
        BookshelfApiHandler handler = new BookshelfApiHandler(stub, 3, clock);

        assertEquals(200, handler.handleInit("alice", "t", "").getStatusCode());
        assertEquals(200, handler.handleInit("alice", "t", "").getStatusCode());
        assertEquals(200, handler.handleInit("alice", "t", "").getStatusCode());

        ApiResponse blocked = handler.handleInit("alice", "t", "");
        assertEquals(429, blocked.getStatusCode());
        assertEquals(1, blocked.getBody().get("error"));
        assertNotNull(blocked.getHeaders().get("Retry-After"));
        assertTrue(Long.parseLong(blocked.getHeaders().get("Retry-After")) >= 1L);

        // User khác không bị ảnh hưởng
        assertEquals(200, handler.handleInit("bob", "t", "").getStatusCode());

        // Trôi qua 61 giây -> alice được gọi lại bình thường
        clock.advanceSeconds(61);
        assertEquals(200, handler.handleInit("alice", "t", "").getStatusCode());
    }

    private static Clock fixedClock(String isoInstant) {
        return Clock.fixed(Instant.parse(isoInstant), BookshelfService.VIETNAM_ZONE);
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant start) {
            this.current = start;
        }

        void advanceSeconds(long seconds) {
            this.current = this.current.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return BookshelfService.VIETNAM_ZONE;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    /**
     * Stub in-memory cho BookshelfService dùng riêng cho PureTest (không đụng DB).
     */
    private static final class StubBookshelfService implements BookshelfService {
        private long nextShelfId = 1L;
        private long nextItemId = 1L;
        private final List<VirtualShelf> shelves = new ArrayList<>();
        private final List<BookshelfItem> items = new ArrayList<>();
        private final Map<String, ReadingGoal> goalsByUser = new LinkedHashMap<>();
        private final int currentYear = 2026;
        private final LocalDateTime now = LocalDateTime.of(2026, 6, 1, 17, 0);

        VirtualShelf seedShelf(String user, String name, String theme) {
            VirtualShelf s = new VirtualShelf(nextShelfId++, user, name, shelves.size(), theme, now, now);
            shelves.add(s);
            return s;
        }

        BookshelfItem seedBook(String user, String barcode, String name, String author, String img,
                               String bookStatus, Long shelfId, int pos, int progress,
                               LocalDateTime startedAt, LocalDateTime finishedAt) {
            BookshelfItem item = new BookshelfItem();
            item.setId(nextItemId++);
            item.setUsername(user);
            item.setBookBarcode(barcode);
            item.setBookName(name);
            item.setBookAuthor(author);
            item.setBookImageUrl(img);
            item.setBookStatus(bookStatus);
            item.setShelfId(shelfId);
            item.setPosition(pos);
            item.setProgressPercent(progress);
            item.setStartedAt(startedAt);
            item.setFinishedAt(finishedAt);
            items.add(item);
            return item;
        }

        void seedGoal(String user, int year, int target) {
            goalsByUser.put(user, new ReadingGoal(1L, user, year, target, countFinished(user, year), now, now));
        }

        private int countFinished(String user, int year) {
            int c = 0;
            for (BookshelfItem i : items) {
                if (user.equals(i.getUsername()) && i.getFinishedAt() != null && i.getFinishedAt().getYear() == year) {
                    c++;
                }
            }
            return c;
        }

        private GoalSnapshot buildGoalSnapshot(String user) {
            int completed = countFinished(user, currentYear);
            ReadingGoal g = goalsByUser.get(user);
            if (g != null) {
                g.setCompletedBooks(completed);
            }
            return new GoalSnapshot(currentYear, g, completed);
        }

        @Override
        public BookshelfSnapshot syncAndLoadSnapshot(String username) {
            List<VirtualShelf> userShelves = new ArrayList<>();
            for (VirtualShelf s : shelves) {
                if (username.equals(s.getUsername())) {
                    userShelves.add(s);
                }
            }
            List<BookshelfItem> userItems = new ArrayList<>();
            for (BookshelfItem i : items) {
                if (username.equals(i.getUsername())) {
                    userItems.add(i);
                }
            }
            return new BookshelfSnapshot(userShelves, userItems, buildGoalSnapshot(username));
        }

        @Override
        public int syncPurchasedBooks(String username) {
            return 0;
        }

        @Override
        public VirtualShelf createShelf(String username, String name, String woodTheme) throws StoreException {
            int count = 0;
            for (VirtualShelf s : shelves) {
                if (username.equals(s.getUsername())) {
                    count++;
                    if (s.getName().equalsIgnoreCase(name)) {
                        throw new StoreException(409, ERR_CONFLICT, "Bạn đã có một kệ tên tương tự");
                    }
                }
            }
            if (count >= MAX_SHELVES_PER_USER) {
                throw new StoreException(400, ERR_SHELF_LIMIT, "Bạn chỉ có thể tạo tối đa 12 kệ sách.");
            }
            return seedShelf(username, name, woodTheme);
        }

        @Override
        public VirtualShelf renameShelf(String username, long shelfId, String newName) throws StoreException {
            VirtualShelf target = findOwnedShelf(username, shelfId);
            for (VirtualShelf s : shelves) {
                if (username.equals(s.getUsername()) && s.getId() != shelfId && s.getName().equalsIgnoreCase(newName)) {
                    throw new StoreException(409, ERR_CONFLICT, "Bạn đã có một kệ tên tương tự");
                }
            }
            target.setName(newName);
            return target;
        }

        @Override
        public VirtualShelf setShelfTheme(String username, long shelfId, String woodTheme) throws StoreException {
            VirtualShelf target = findOwnedShelf(username, shelfId);
            target.setWoodTheme(woodTheme);
            return target;
        }

        @Override
        public List<VirtualShelf> reorderShelves(String username, List<Long> shelfIds) throws StoreException {
            List<VirtualShelf> out = new ArrayList<>();
            int idx = 0;
            for (Long id : shelfIds) {
                VirtualShelf s = findOwnedShelf(username, id);
                s.setSortOrder(idx++);
                out.add(s);
            }
            return out;
        }

        @Override
        public List<BookshelfItem> deleteShelf(String username, long shelfId) throws StoreException {
            VirtualShelf target = findOwnedShelf(username, shelfId);
            shelves.remove(target);
            List<BookshelfItem> warehouse = new ArrayList<>();
            for (BookshelfItem i : items) {
                if (username.equals(i.getUsername())) {
                    if (Objects.equals(i.getShelfId(), shelfId)) {
                        i.setShelfId(null);
                    }
                    if (i.getShelfId() == null) {
                        warehouse.add(i);
                    }
                }
            }
            return warehouse;
        }

        @Override
        public BookshelfItem moveItem(String username, String bookBarcode, Long targetShelfId, Integer targetPosition)
                throws StoreException {
            BookshelfItem item = findOwnedItem(username, bookBarcode);
            if (targetShelfId != null) {
                findOwnedShelf(username, targetShelfId);
            }
            item.setShelfId(targetShelfId);
            item.setPosition(targetPosition != null ? targetPosition : 0);
            return item;
        }

        @Override
        public List<BookshelfItem> reorderItems(String username, Long shelfId, List<String> orderedBarcodes)
                throws StoreException {
            if (shelfId != null) {
                findOwnedShelf(username, shelfId);
            }
            List<BookshelfItem> out = new ArrayList<>();
            int pos = 0;
            for (String bc : orderedBarcodes) {
                BookshelfItem i = findOwnedItem(username, bc);
                i.setPosition(pos++);
                out.add(i);
            }
            return out;
        }

        @Override
        public ProgressUpdateResult updateProgress(String username, String bookBarcode, int progressPercent)
                throws StoreException {
            BookshelfItem item = findOwnedItem(username, bookBarcode);
            GoalSnapshot before = buildGoalSnapshot(username);
            int prev = item.getProgressPercent();
            item.setProgressPercent(progressPercent);
            if (progressPercent > 0 && item.getStartedAt() == null) {
                item.setStartedAt(now);
            }
            boolean justFinished = false;
            if (progressPercent == 100) {
                if (prev < 100) {
                    item.setFinishedAt(now);
                    justFinished = true;
                }
            } else {
                item.setFinishedAt(null);
            }
            GoalSnapshot after = buildGoalSnapshot(username);
            boolean goalReached = after.getGoal() != null
                    && before.getCompletedBooks() < after.getGoal().getTargetBooks()
                    && after.getCompletedBooks() >= after.getGoal().getTargetBooks();
            return new ProgressUpdateResult(item, justFinished, after, goalReached);
        }

        @Override
        public ReadingGoal setCurrentYearGoal(String username, int targetBooks) {
            seedGoal(username, currentYear, targetBooks);
            return goalsByUser.get(username);
        }

        @Override
        public GoalSnapshot deleteCurrentYearGoal(String username) throws StoreException {
            if (goalsByUser.remove(username) == null) {
                throw new StoreException(404, ERR_NOT_FOUND, "Bạn chưa thiết lập mục tiêu đọc cho năm hiện tại.");
            }
            return buildGoalSnapshot(username);
        }

        private VirtualShelf findOwnedShelf(String username, long shelfId) throws StoreException {
            for (VirtualShelf s : shelves) {
                if (s.getId() == shelfId && username.equals(s.getUsername())) {
                    return s;
                }
            }
            throw new StoreException(404, ERR_NOT_FOUND, "Không tìm thấy kệ sách.");
        }

        private BookshelfItem findOwnedItem(String username, String barcode) throws StoreException {
            for (BookshelfItem i : items) {
                if (username.equals(i.getUsername()) && barcode.equals(i.getBookBarcode())) {
                    return i;
                }
            }
            throw new StoreException(404, ERR_NOT_FOUND, "Không tìm thấy sách trong tủ sách của bạn.");
        }
    }
}
