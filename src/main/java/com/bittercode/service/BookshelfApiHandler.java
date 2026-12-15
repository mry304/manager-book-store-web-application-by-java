package com.bittercode.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.bittercode.model.BookshelfItem;
import com.bittercode.model.ReadingGoal;
import com.bittercode.model.ReadingStatus;
import com.bittercode.model.StoreException;
import com.bittercode.model.VirtualShelf;
import com.bittercode.service.AssistantApiHandler.ApiResponse;
import com.bittercode.service.BookshelfService.BookshelfSnapshot;
import com.bittercode.service.BookshelfService.GoalSnapshot;
import com.bittercode.service.BookshelfService.ProgressUpdateResult;
import com.bittercode.service.impl.BookshelfServiceImpl;
import com.bittercode.util.StoreUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Lớp xử lý nghiệp vụ các endpoint JSON /api/bookshelf/* (chỉ dành cho CUSTOMER),
 * tách khỏi HttpServletRequest/Response để kiểm thử thuần bằng JUnit 5.
 *
 * Mọi JSON trả về đều tuần tự hóa qua Jackson ObjectMapper (không ghép chuỗi).
 */
public class BookshelfApiHandler {

    private static final Logger LOGGER = Logger.getLogger(BookshelfApiHandler.class.getName());
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static final String CSRF_HEADER_NAME = AssistantApiHandler.CSRF_HEADER_NAME;
    public static final int MAX_REQUEST_BODY_BYTES = 16 * 1024; // 16 KB
    public static final int DEFAULT_RATE_LIMIT_PER_MIN = 120;
    public static final long RATE_WINDOW_MILLIS = 60_000L;

    private final BookshelfService bookshelfService;
    private final UserRateLimiter rateLimiter;

    public BookshelfApiHandler() {
        this(new BookshelfServiceImpl(), new UserRateLimiter(DEFAULT_RATE_LIMIT_PER_MIN, Clock.systemUTC()));
    }

    public BookshelfApiHandler(BookshelfService bookshelfService, int rateLimitPerMin, Clock clock) {
        this(bookshelfService, new UserRateLimiter(rateLimitPerMin, clock));
    }

    BookshelfApiHandler(BookshelfService bookshelfService, UserRateLimiter rateLimiter) {
        if (bookshelfService == null || rateLimiter == null) {
            throw new IllegalArgumentException("Dependencies must not be null");
        }
        this.bookshelfService = bookshelfService;
        this.rateLimiter = rateLimiter;
    }

    // =========================================================================
    // Kiểm tra phân quyền & CSRF thuần (dùng chung cho BookshelfServletSupport và PureTest)
    // =========================================================================

    /**
     * Chỉ cho phép phiên CUSTOMER (khách vãng lai và SELLER đều nhận 403 JSON).
     * Trả về null nếu hợp lệ, hoặc ApiResponse 403 nếu bị chặn.
     */
    public static ApiResponse checkCustomerAuthorization(boolean isCustomerLoggedIn,
                                                         boolean isSellerLoggedIn,
                                                         String customerUsername) {
        if (!isCustomerLoggedIn || isSellerLoggedIn
                || customerUsername == null || customerUsername.trim().isEmpty()) {
            return ApiResponse.error(403, "Access denied");
        }
        return null;
    }

    /**
     * Kiểm tra kết quả CSRF token; trả về null nếu hợp lệ, hoặc ApiResponse 403 nếu sai/hết hạn.
     */
    public static ApiResponse checkCsrfValidation(boolean isValidCsrf) {
        if (!isValidCsrf) {
            return ApiResponse.error(403,
                    "Phiên làm việc không hợp lệ hoặc đã hết hạn. Vui lòng tải lại trang.");
        }
        return null;
    }

    // =========================================================================
    // 1. GET /api/bookshelf/init
    // =========================================================================

    public ApiResponse handleInit(String username, String csrfToken, String contextPath) {
        String cleanUser = username != null ? username.trim() : "";
        ApiResponse rateBlocked = checkRateLimit(cleanUser);
        if (rateBlocked != null) {
            return rateBlocked;
        }

        try {
            BookshelfSnapshot snapshot = bookshelfService.syncAndLoadSnapshot(cleanUser);

            // Gom sách theo shelfId và kho (shelf_id == null)
            Map<Long, List<Map<String, Object>>> booksByShelf = new HashMap<>();
            List<Map<String, Object>> warehouse = new ArrayList<>();

            int totalBooks = 0;
            int finishedBooks = 0;
            int readingBooks = 0;
            int notStartedBooks = 0;

            for (BookshelfItem item : snapshot.getItems()) {
                totalBooks++;
                ReadingStatus status = item.getReadingStatus();
                if (status == ReadingStatus.FINISHED) {
                    finishedBooks++;
                } else if (status == ReadingStatus.READING) {
                    readingBooks++;
                } else {
                    notStartedBooks++;
                }

                Map<String, Object> serializedItem = serializeItem(item, contextPath);
                if (item.getShelfId() == null) {
                    warehouse.add(serializedItem);
                } else {
                    booksByShelf.computeIfAbsent(item.getShelfId(), k -> new ArrayList<>())
                            .add(serializedItem);
                }
            }

            List<Map<String, Object>> shelfList = new ArrayList<>(snapshot.getShelves().size());
            for (VirtualShelf shelf : snapshot.getShelves()) {
                List<Map<String, Object>> shelfBooks = booksByShelf.getOrDefault(shelf.getId(), Collections.emptyList());
                shelfList.add(serializeShelf(shelf, shelfBooks));
            }

            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("totalBooks", totalBooks);
            summary.put("finishedBooks", finishedBooks);
            summary.put("readingBooks", readingBooks);
            summary.put("notStartedBooks", notStartedBooks);

            Map<String, Object> limits = new LinkedHashMap<>();
            limits.put("maxShelves", BookshelfService.MAX_SHELVES_PER_USER);
            limits.put("maxShelfNameLength", BookshelfService.MAX_SHELF_NAME_LENGTH);
            limits.put("minGoalTarget", BookshelfService.MIN_GOAL_TARGET_BOOKS);
            limits.put("maxGoalTarget", BookshelfService.MAX_GOAL_TARGET_BOOKS);
            limits.put("allowedWoodThemes", new ArrayList<>(BookshelfService.ALLOWED_WOOD_THEMES));

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("csrfToken", csrfToken != null ? csrfToken : "");
            body.put("shelves", shelfList);
            body.put("warehouse", warehouse);
            body.put("goal", serializeGoalSnapshot(snapshot.getGoal()));
            body.put("summary", summary);
            body.put("limits", limits);

            return ApiResponse.ok(body);
        } catch (StoreException e) {
            return mapStoreExceptionToResponse(e);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "[BookshelfApiHandler] Unexpected error in handleInit", e);
            return ApiResponse.error(500, "Không thể tải dữ liệu tủ sách lúc này. Vui lòng thử lại sau.");
        }
    }

    // =========================================================================
    // 2. POST /api/bookshelf/shelves
    //    action: create | rename | set_theme | reorder | delete
    // =========================================================================

    public ApiResponse handleShelves(String username, String contentType, String rawBody, String contextPath) {
        String cleanUser = username != null ? username.trim() : "";
        ApiResponse rateBlocked = checkRateLimit(cleanUser);
        if (rateBlocked != null) {
            return rateBlocked;
        }

        ParsedJson parsed = parseJsonRequest(contentType, rawBody);
        if (parsed.errorResponse != null) {
            return parsed.errorResponse;
        }
        JsonNode root = parsed.root;
        String action = readAction(root);
        if (action == null) {
            return ApiResponse.error(400, "Thiếu trường action hợp lệ.");
        }

        try {
            switch (action) {
                case "create": {
                    if (!root.has("name") || !root.get("name").isTextual()) {
                        return ApiResponse.error(400, "Vui lòng nhập tên kệ sách.");
                    }
                    String name = BookshelfServiceImpl.validateAndNormalizeShelfName(root.get("name").asText());

                    String woodTheme = null;
                    if (root.has("woodTheme") && !root.get("woodTheme").isNull()) {
                        if (!root.get("woodTheme").isTextual()) {
                            return ApiResponse.error(400,
                                    "Tông gỗ không hợp lệ. Chỉ chấp nhận: oak, walnut, maple, mahogany, espresso.");
                        }
                        woodTheme = BookshelfServiceImpl.validateAndNormalizeWoodTheme(
                                root.get("woodTheme").asText(), false);
                    }

                    VirtualShelf created = bookshelfService.createShelf(cleanUser, name, woodTheme);
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("shelf", serializeShelf(created, Collections.emptyList()));
                    return ApiResponse.ok(body);
                }

                case "rename": {
                    Long shelfId = readRequiredPositiveLong(root, "shelfId");
                    if (shelfId == null) {
                        return ApiResponse.error(400, "Mã kệ sách không hợp lệ.");
                    }
                    if (!root.has("name") || !root.get("name").isTextual()) {
                        return ApiResponse.error(400, "Vui lòng nhập tên kệ sách mới.");
                    }
                    String newName = BookshelfServiceImpl.validateAndNormalizeShelfName(root.get("name").asText());

                    VirtualShelf updated = bookshelfService.renameShelf(cleanUser, shelfId, newName);
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("shelf", serializeShelfMetadata(updated));
                    return ApiResponse.ok(body);
                }

                case "set_theme": {
                    Long shelfId = readRequiredPositiveLong(root, "shelfId");
                    if (shelfId == null) {
                        return ApiResponse.error(400, "Mã kệ sách không hợp lệ.");
                    }
                    if (!root.has("woodTheme") || !root.get("woodTheme").isTextual()) {
                        return ApiResponse.error(400,
                                "Tông gỗ không hợp lệ. Chỉ chấp nhận: oak, walnut, maple, mahogany, espresso.");
                    }
                    String woodTheme = BookshelfServiceImpl.validateAndNormalizeWoodTheme(
                            root.get("woodTheme").asText(), false);

                    VirtualShelf updated = bookshelfService.setShelfTheme(cleanUser, shelfId, woodTheme);
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("shelf", serializeShelfMetadata(updated));
                    return ApiResponse.ok(body);
                }

                case "reorder": {
                    JsonNode idsNode = root.get("shelfIds");
                    if (idsNode == null || !idsNode.isArray() || idsNode.size() == 0) {
                        return ApiResponse.error(400, "Danh sách shelfIds không hợp lệ.");
                    }
                    List<Long> shelfIds = new ArrayList<>(idsNode.size());
                    for (JsonNode n : idsNode) {
                        if (n == null || !n.isIntegralNumber() || n.asLong() <= 0) {
                            return ApiResponse.error(400, "Danh sách shelfIds chứa mã kệ không hợp lệ.");
                        }
                        shelfIds.add(n.asLong());
                    }

                    List<VirtualShelf> reordered = bookshelfService.reorderShelves(cleanUser, shelfIds);
                    List<Map<String, Object>> shelfMetaList = new ArrayList<>(reordered.size());
                    for (VirtualShelf s : reordered) {
                        shelfMetaList.add(serializeShelfMetadata(s));
                    }
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("shelves", shelfMetaList);
                    return ApiResponse.ok(body);
                }

                case "delete": {
                    Long shelfId = readRequiredPositiveLong(root, "shelfId");
                    if (shelfId == null) {
                        return ApiResponse.error(400, "Mã kệ sách không hợp lệ.");
                    }
                    List<BookshelfItem> updatedWarehouse = bookshelfService.deleteShelf(cleanUser, shelfId);
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("deleted", true);
                    body.put("shelfId", shelfId);
                    body.put("warehouse", serializeItemList(updatedWarehouse, contextPath));
                    return ApiResponse.ok(body);
                }

                default:
                    return ApiResponse.error(400, "Hành động không được hỗ trợ.");
            }
        } catch (StoreException e) {
            return mapStoreExceptionToResponse(e);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "[BookshelfApiHandler] Unexpected error in handleShelves", e);
            return ApiResponse.error(500, "Không thể xử lý yêu cầu kệ sách lúc này. Vui lòng thử lại sau.");
        }
    }

    // =========================================================================
    // 3. POST /api/bookshelf/items
    //    action: move | reorder
    // =========================================================================

    public ApiResponse handleItems(String username, String contentType, String rawBody, String contextPath) {
        String cleanUser = username != null ? username.trim() : "";
        ApiResponse rateBlocked = checkRateLimit(cleanUser);
        if (rateBlocked != null) {
            return rateBlocked;
        }

        ParsedJson parsed = parseJsonRequest(contentType, rawBody);
        if (parsed.errorResponse != null) {
            return parsed.errorResponse;
        }
        JsonNode root = parsed.root;
        String action = readAction(root);
        if (action == null) {
            return ApiResponse.error(400, "Thiếu trường action hợp lệ.");
        }

        try {
            switch (action) {
                case "move": {
                    if (!root.has("barcode") || !root.get("barcode").isTextual()
                            || root.get("barcode").asText().trim().isEmpty()) {
                        return ApiResponse.error(400, "Thiếu mã sách (barcode).");
                    }
                    String barcode = root.get("barcode").asText().trim();

                    Long targetShelfId = null;
                    if (root.has("targetShelfId") && !root.get("targetShelfId").isNull()) {
                        JsonNode shelfNode = root.get("targetShelfId");
                        if (!shelfNode.isIntegralNumber() || shelfNode.asLong() <= 0) {
                            return ApiResponse.error(400, "Mã kệ sách đích không hợp lệ.");
                        }
                        targetShelfId = shelfNode.asLong();
                    }

                    Integer targetPosition = null;
                    if (root.has("targetPosition") && !root.get("targetPosition").isNull()) {
                        JsonNode posNode = root.get("targetPosition");
                        if (!posNode.isIntegralNumber() || posNode.asInt() < 0) {
                            return ApiResponse.error(400, "Vị trí đích phải là số nguyên không âm.");
                        }
                        targetPosition = posNode.asInt();
                    }

                    BookshelfItem moved = bookshelfService.moveItem(cleanUser, barcode, targetShelfId, targetPosition);
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("item", serializeItem(moved, contextPath));
                    return ApiResponse.ok(body);
                }

                case "reorder": {
                    Long shelfId = null;
                    if (root.has("shelfId") && !root.get("shelfId").isNull()) {
                        JsonNode shelfNode = root.get("shelfId");
                        if (!shelfNode.isIntegralNumber() || shelfNode.asLong() <= 0) {
                            return ApiResponse.error(400, "Mã kệ sách không hợp lệ.");
                        }
                        shelfId = shelfNode.asLong();
                    }

                    JsonNode barcodesNode = root.get("barcodes");
                    if (barcodesNode == null || !barcodesNode.isArray() || barcodesNode.size() == 0) {
                        return ApiResponse.error(400, "Danh sách mã sách (barcodes) không hợp lệ.");
                    }
                    List<String> barcodes = new ArrayList<>(barcodesNode.size());
                    for (JsonNode n : barcodesNode) {
                        if (n == null || !n.isTextual() || n.asText().trim().isEmpty()) {
                            return ApiResponse.error(400, "Danh sách barcodes chứa phần tử không hợp lệ.");
                        }
                        barcodes.add(n.asText().trim());
                    }

                    List<BookshelfItem> reordered = bookshelfService.reorderItems(cleanUser, shelfId, barcodes);
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("shelfId", shelfId);
                    body.put("items", serializeItemList(reordered, contextPath));
                    return ApiResponse.ok(body);
                }

                default:
                    return ApiResponse.error(400, "Hành động không được hỗ trợ.");
            }
        } catch (StoreException e) {
            return mapStoreExceptionToResponse(e);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "[BookshelfApiHandler] Unexpected error in handleItems", e);
            return ApiResponse.error(500, "Không thể cập nhật vị trí sách lúc này. Vui lòng thử lại sau.");
        }
    }

    // =========================================================================
    // 4. POST /api/bookshelf/progress
    //    action: update
    // =========================================================================

    public ApiResponse handleProgress(String username, String contentType, String rawBody, String contextPath) {
        String cleanUser = username != null ? username.trim() : "";
        ApiResponse rateBlocked = checkRateLimit(cleanUser);
        if (rateBlocked != null) {
            return rateBlocked;
        }

        ParsedJson parsed = parseJsonRequest(contentType, rawBody);
        if (parsed.errorResponse != null) {
            return parsed.errorResponse;
        }
        JsonNode root = parsed.root;
        String action = readAction(root);
        if (action == null) {
            return ApiResponse.error(400, "Thiếu trường action hợp lệ.");
        }
        if (!"update".equals(action)) {
            return ApiResponse.error(400, "Hành động không được hỗ trợ.");
        }

        if (!root.has("barcode") || !root.get("barcode").isTextual()
                || root.get("barcode").asText().trim().isEmpty()) {
            return ApiResponse.error(400, "Thiếu mã sách (barcode).");
        }
        String barcode = root.get("barcode").asText().trim();

        JsonNode percentNode = root.get("percent");
        if (percentNode == null || !percentNode.isIntegralNumber()) {
            return ApiResponse.error(400, "Tiến độ đọc (percent) phải là số nguyên từ 0 đến 100.");
        }
        long rawPercent = percentNode.asLong();
        if (rawPercent < BookshelfService.MIN_PROGRESS_PERCENT || rawPercent > BookshelfService.MAX_PROGRESS_PERCENT) {
            return ApiResponse.error(400, "Tiến độ đọc (percent) phải nằm trong khoảng từ 0 đến 100.");
        }

        try {
            ProgressUpdateResult result = bookshelfService.updateProgress(cleanUser, barcode, (int) rawPercent);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("item", serializeItem(result.getItem(), contextPath));
            body.put("justFinished", result.isJustFinished());
            body.put("goal", serializeGoalSnapshot(result.getGoal()));
            body.put("goalReached", result.isGoalReached());
            return ApiResponse.ok(body);
        } catch (StoreException e) {
            return mapStoreExceptionToResponse(e);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "[BookshelfApiHandler] Unexpected error in handleProgress", e);
            return ApiResponse.error(500, "Không thể cập nhật tiến độ đọc lúc này. Vui lòng thử lại sau.");
        }
    }

    // =========================================================================
    // 5. POST /api/bookshelf/goals
    //    action: set | delete
    // =========================================================================

    public ApiResponse handleGoals(String username, String contentType, String rawBody) {
        String cleanUser = username != null ? username.trim() : "";
        ApiResponse rateBlocked = checkRateLimit(cleanUser);
        if (rateBlocked != null) {
            return rateBlocked;
        }

        ParsedJson parsed = parseJsonRequest(contentType, rawBody);
        if (parsed.errorResponse != null) {
            return parsed.errorResponse;
        }
        JsonNode root = parsed.root;
        String action = readAction(root);
        if (action == null) {
            return ApiResponse.error(400, "Thiếu trường action hợp lệ.");
        }

        try {
            switch (action) {
                case "set": {
                    JsonNode targetNode = root.get("targetBooks");
                    if (targetNode == null || !targetNode.isIntegralNumber()) {
                        return ApiResponse.error(400,
                                "Mục tiêu đọc (targetBooks) phải là số nguyên từ "
                                        + BookshelfService.MIN_GOAL_TARGET_BOOKS + " đến "
                                        + BookshelfService.MAX_GOAL_TARGET_BOOKS + " cuốn.");
                    }
                    long rawTarget = targetNode.asLong();
                    if (rawTarget < BookshelfService.MIN_GOAL_TARGET_BOOKS
                            || rawTarget > BookshelfService.MAX_GOAL_TARGET_BOOKS) {
                        return ApiResponse.error(400,
                                "Mục tiêu đọc (targetBooks) phải từ "
                                        + BookshelfService.MIN_GOAL_TARGET_BOOKS + " đến "
                                        + BookshelfService.MAX_GOAL_TARGET_BOOKS + " cuốn.");
                    }

                    ReadingGoal saved = bookshelfService.setCurrentYearGoal(cleanUser, (int) rawTarget);
                    GoalSnapshot snapshot = new GoalSnapshot(
                            saved.getGoalYear(), saved, saved.getCompletedBooks());
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("goal", serializeGoalSnapshot(snapshot));
                    return ApiResponse.ok(body);
                }

                case "delete": {
                    GoalSnapshot snapshot = bookshelfService.deleteCurrentYearGoal(cleanUser);
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("deleted", true);
                    body.put("goal", serializeGoalSnapshot(snapshot));
                    return ApiResponse.ok(body);
                }

                default:
                    return ApiResponse.error(400, "Hành động không được hỗ trợ.");
            }
        } catch (StoreException e) {
            return mapStoreExceptionToResponse(e);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "[BookshelfApiHandler] Unexpected error in handleGoals", e);
            return ApiResponse.error(500, "Không thể cập nhật mục tiêu đọc lúc này. Vui lòng thử lại sau.");
        }
    }

    // =========================================================================
    // JSON serialization & helper methods
    // =========================================================================

    private ApiResponse checkRateLimit(String username) {
        if (username == null || username.isEmpty()) {
            return ApiResponse.error(403, "Access denied");
        }
        long retryAfter = rateLimiter.tryAcquire(username);
        if (retryAfter > 0L) {
            Map<String, String> headers = Collections.singletonMap("Retry-After", String.valueOf(retryAfter));
            return ApiResponse.error(429,
                    "Bạn đang thao tác quá nhanh. Vui lòng thử lại sau khoảng " + retryAfter + " giây.",
                    headers);
        }
        return null;
    }

    private static ParsedJson parseJsonRequest(String contentType, String rawBody) {
        if (!AssistantApiHandler.isJsonContentType(contentType)) {
            return ParsedJson.error(ApiResponse.error(415, "Content-Type phải là application/json."));
        }
        if (rawBody == null || rawBody.trim().isEmpty()) {
            return ParsedJson.error(ApiResponse.error(400, "Dữ liệu yêu cầu không được rỗng."));
        }
        try {
            JsonNode root = MAPPER.readTree(rawBody);
            if (root == null || !root.isObject()) {
                return ParsedJson.error(ApiResponse.error(400, "Dữ liệu JSON không hợp lệ."));
            }
            return ParsedJson.ok(root);
        } catch (Exception e) {
            return ParsedJson.error(ApiResponse.error(400, "Dữ liệu JSON không hợp lệ."));
        }
    }

    private static String readAction(JsonNode root) {
        if (root == null || !root.has("action") || !root.get("action").isTextual()) {
            return null;
        }
        String action = root.get("action").asText().trim().toLowerCase(Locale.ROOT);
        return action.isEmpty() ? null : action;
    }

    private static Long readRequiredPositiveLong(JsonNode root, String field) {
        if (root == null || !root.has(field) || !root.get(field).isIntegralNumber()) {
            return null;
        }
        long value = root.get(field).asLong();
        return value > 0 ? value : null;
    }

    private static ApiResponse mapStoreExceptionToResponse(StoreException ex) {
        int status = ex.getStatusCode();
        if (status == 400 || status == 403 || status == 404 || status == 409) {
            String msg = (ex.getErrorMessage() != null && !ex.getErrorMessage().trim().isEmpty())
                    ? ex.getErrorMessage()
                    : "Yêu cầu không hợp lệ.";
            return ApiResponse.error(status, msg);
        }
        LOGGER.log(Level.WARNING,
                "[BookshelfApiHandler] StoreException status=" + status + ", code=" + ex.getErrorCode());
        return ApiResponse.error(500, "Đã xảy ra lỗi hệ thống. Vui lòng thử lại sau.");
    }

    private static Map<String, Object> serializeShelfMetadata(VirtualShelf shelf) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", shelf.getId());
        map.put("name", shelf.getName());
        map.put("sortOrder", shelf.getSortOrder());
        map.put("woodTheme", shelf.getWoodTheme());
        return map;
    }

    private static Map<String, Object> serializeShelf(VirtualShelf shelf, List<Map<String, Object>> books) {
        Map<String, Object> map = serializeShelfMetadata(shelf);
        map.put("books", books != null ? books : Collections.emptyList());
        return map;
    }

    private static List<Map<String, Object>> serializeItemList(List<BookshelfItem> items, String contextPath) {
        if (items == null || items.isEmpty()) {
            return Collections.emptyList();
        }
        List<Map<String, Object>> list = new ArrayList<>(items.size());
        for (BookshelfItem item : items) {
            list.add(serializeItem(item, contextPath));
        }
        return list;
    }

    private static Map<String, Object> serializeItem(BookshelfItem item, String contextPath) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("barcode", item.getBookBarcode());
        map.put("name", item.getBookName() != null ? item.getBookName() : "");
        map.put("author", item.getBookAuthor() != null ? item.getBookAuthor() : "");
        map.put("imageUrl", StoreUtil.resolveBookImageUrl(contextPath, item.getBookImageUrl()));
        map.put("isConsigned", item.isConsigned());
        map.put("progressPercent", item.getProgressPercent());
        map.put("status", item.getReadingStatus().name());
        map.put("shelfId", item.getShelfId());
        map.put("position", item.getPosition());
        map.put("startedAt", formatVietnamDateTime(item.getStartedAt()));
        map.put("finishedAt", formatVietnamDateTime(item.getFinishedAt()));
        return map;
    }

    private static Map<String, Object> serializeGoalSnapshot(GoalSnapshot snapshot) {
        if (snapshot == null) {
            return null;
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("year", snapshot.getYear());
        map.put("targetBooks", snapshot.getTargetBooks());
        map.put("completedBooks", snapshot.getCompletedBooks());
        map.put("reached", snapshot.isReached());
        return map;
    }

    private static String formatVietnamDateTime(LocalDateTime dateTime) {
        if (dateTime == null) {
            return null;
        }
        return dateTime.atZone(BookshelfService.VIETNAM_ZONE)
                .toOffsetDateTime()
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    private static final class ParsedJson {
        final JsonNode root;
        final ApiResponse errorResponse;

        private ParsedJson(JsonNode root, ApiResponse errorResponse) {
            this.root = root;
            this.errorResponse = errorResponse;
        }

        static ParsedJson ok(JsonNode root) {
            return new ParsedJson(root, null);
        }

        static ParsedJson error(ApiResponse errorResponse) {
            return new ParsedJson(null, errorResponse);
        }
    }

    /**
     * Bộ giới hạn tần suất theo từng người dùng (sliding window 1 phút, thread-safe).
     * Trả về 0 nếu được phép, hoặc số giây cần chờ (>= 1) cho header Retry-After nếu vượt ngưỡng.
     */
    static final class UserRateLimiter {
        private static final int CLEANUP_EVERY_N_CALLS = 128;
        private static final int CLEANUP_SIZE_THRESHOLD = 100;

        private final int maxPerMinute;
        private final Clock clock;
        private final Map<String, Deque<Long>> userTimestamps = new HashMap<>();
        private long callCount = 0L;

        UserRateLimiter(int maxPerMinute, Clock clock) {
            if (maxPerMinute <= 0 || clock == null) {
                throw new IllegalArgumentException("Invalid rate limiter configuration");
            }
            this.maxPerMinute = maxPerMinute;
            this.clock = clock;
        }

        synchronized long tryAcquire(String username) {
            String key = username.trim().toLowerCase(Locale.ROOT);
            long now = clock.millis();
            long cutoff = now - RATE_WINDOW_MILLIS;

            callCount++;
            if (callCount % CLEANUP_EVERY_N_CALLS == 0 || userTimestamps.size() > CLEANUP_SIZE_THRESHOLD) {
                pruneAll(cutoff);
            }

            Deque<Long> deque = userTimestamps.get(key);
            if (deque != null) {
                pruneDeque(deque, cutoff);
                if (deque.isEmpty()) {
                    userTimestamps.remove(key);
                    deque = null;
                }
            }

            if (deque != null && deque.size() >= maxPerMinute) {
                Long oldest = deque.peekFirst();
                long remainingMs = oldest != null ? (oldest + RATE_WINDOW_MILLIS) - now : 1000L;
                return Math.max(1L, (remainingMs + 999L) / 1000L);
            }

            if (deque == null) {
                deque = new ArrayDeque<>();
                userTimestamps.put(key, deque);
            }
            deque.addLast(now);
            return 0L;
        }

        private void pruneAll(long cutoff) {
            Iterator<Map.Entry<String, Deque<Long>>> it = userTimestamps.entrySet().iterator();
            while (it.hasNext()) {
                Deque<Long> d = it.next().getValue();
                pruneDeque(d, cutoff);
                if (d.isEmpty()) {
                    it.remove();
                }
            }
        }

        private static void pruneDeque(Deque<Long> deque, long cutoff) {
            while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                deque.removeFirst();
            }
        }
    }
}
