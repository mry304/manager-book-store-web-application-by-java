package com.bittercode.util;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Bộ giới hạn tần suất (sliding window) thuần Java, an toàn đa luồng cho Trợ lý AI:
 * - Theo người dùng (username): tối đa AI_RATE_USER_PER_MIN lượt/phút và AI_RATE_USER_PER_DAY lượt/ngày.
 * - Toàn hệ thống: tối đa AI_RATE_GLOBAL_PER_DAY lượt/ngày.
 *
 * Lưu ý thiết kế: bộ đếm nằm trong bộ nhớ (in-memory) nên sẽ mất khi khởi động lại ứng dụng
 * (chấp nhận được ở phạm vi hiện tại để tránh thêm phụ thuộc/ghi DB cho mỗi lượt gọi).
 */
public class AiRateLimiter {

    public static final long MINUTE_WINDOW_MILLIS = 60_000L;
    public static final long DAY_WINDOW_MILLIS = 24L * 60L * 60L * 1000L;

    private static final int CLEANUP_EVERY_N_CALLS = 64;
    private static final int CLEANUP_MAP_SIZE_THRESHOLD = 100;

    private static volatile AiRateLimiter defaultInstance;

    private final int userPerMin;
    private final int userPerDay;
    private final int globalPerDay;
    private final Clock clock;

    private final Map<String, Deque<Long>> userTimestamps = new HashMap<>();
    private final Deque<Long> globalTimestamps = new ArrayDeque<>();
    private long acquireCallCount = 0L;

    public AiRateLimiter(int userPerMin, int userPerDay, int globalPerDay) {
        this(userPerMin, userPerDay, globalPerDay, Clock.systemUTC());
    }

    public AiRateLimiter(int userPerMin, int userPerDay, int globalPerDay, Clock clock) {
        if (userPerMin <= 0 || userPerDay <= 0 || globalPerDay <= 0) {
            throw new IllegalArgumentException("Rate limits must be positive integers");
        }
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.userPerMin = userPerMin;
        this.userPerDay = userPerDay;
        this.globalPerDay = globalPerDay;
        this.clock = clock;
    }

    /**
     * Singleton mặc định đọc ngưỡng từ AiConfig (dùng khi tích hợp servlet ở Giai đoạn 3).
     */
    public static AiRateLimiter getDefault() {
        AiRateLimiter instance = defaultInstance;
        if (instance == null) {
            synchronized (AiRateLimiter.class) {
                if (defaultInstance == null) {
                    defaultInstance = new AiRateLimiter(
                            AiConfig.getRateUserPerMin(),
                            AiConfig.getRateUserPerDay(),
                            AiConfig.getRateGlobalPerDay());
                }
                instance = defaultInstance;
            }
        }
        return instance;
    }

    /**
     * Kiểm tra và ghi nhận 1 lượt gọi của username một cách nguyên tử (thread-safe).
     * Thứ tự kiểm tra: trần toàn hệ thống trong ngày -> giới hạn ngày của user -> giới hạn phút của user.
     */
    public synchronized AcquireResult tryAcquire(String username) {
        String key = normalizeUsername(username);
        long now = clock.millis();

        // Dọn dữ liệu quá 24 giờ để tránh phình bộ nhớ
        pruneOlderThan(globalTimestamps, now - DAY_WINDOW_MILLIS);
        acquireCallCount++;
        if (acquireCallCount % CLEANUP_EVERY_N_CALLS == 0 || userTimestamps.size() > CLEANUP_MAP_SIZE_THRESHOLD) {
            pruneAllUsers(now);
        }

        Deque<Long> userDeque = userTimestamps.get(key);
        if (userDeque != null) {
            pruneOlderThan(userDeque, now - DAY_WINDOW_MILLIS);
            if (userDeque.isEmpty()) {
                userTimestamps.remove(key);
                userDeque = null;
            }
        }

        // 1. Trần toàn hệ thống theo ngày
        if (globalTimestamps.size() >= globalPerDay) {
            long retryAfter = computeRetryAfterSeconds(globalTimestamps.peekFirst(), DAY_WINDOW_MILLIS, now);
            return AcquireResult.blocked(BlockReason.GLOBAL_PER_DAY, retryAfter);
        }

        // 2. Giới hạn theo ngày của người dùng
        if (userDeque != null && userDeque.size() >= userPerDay) {
            long retryAfter = computeRetryAfterSeconds(userDeque.peekFirst(), DAY_WINDOW_MILLIS, now);
            return AcquireResult.blocked(BlockReason.USER_PER_DAY, retryAfter);
        }

        // 3. Giới hạn theo phút của người dùng
        if (userDeque != null) {
            int inLastMinute = 0;
            Long oldestInMinute = null;
            long minuteCutoff = now - MINUTE_WINDOW_MILLIS;
            for (Long ts : userDeque) {
                if (ts > minuteCutoff) {
                    if (oldestInMinute == null) {
                        oldestInMinute = ts;
                    }
                    inLastMinute++;
                }
            }
            if (inLastMinute >= userPerMin) {
                long retryAfter = computeRetryAfterSeconds(oldestInMinute, MINUTE_WINDOW_MILLIS, now);
                return AcquireResult.blocked(BlockReason.USER_PER_MINUTE, retryAfter);
            }
        }

        // Hợp lệ -> ghi nhận lượt gọi
        if (userDeque == null) {
            userDeque = new ArrayDeque<>();
            userTimestamps.put(key, userDeque);
        }
        userDeque.addLast(now);
        globalTimestamps.addLast(now);
        return AcquireResult.allowed();
    }

    /**
     * Chủ động dọn các mục đã hết hạn 24 giờ.
     */
    public synchronized void cleanupExpired() {
        long now = clock.millis();
        pruneOlderThan(globalTimestamps, now - DAY_WINDOW_MILLIS);
        pruneAllUsers(now);
    }

    public synchronized int getTrackedUserCount() {
        return userTimestamps.size();
    }

    private void pruneAllUsers(long now) {
        long dayCutoff = now - DAY_WINDOW_MILLIS;
        Iterator<Map.Entry<String, Deque<Long>>> it = userTimestamps.entrySet().iterator();
        while (it.hasNext()) {
            Deque<Long> deque = it.next().getValue();
            pruneOlderThan(deque, dayCutoff);
            if (deque.isEmpty()) {
                it.remove();
            }
        }
    }

    private static void pruneOlderThan(Deque<Long> deque, long cutoffMillis) {
        while (!deque.isEmpty() && deque.peekFirst() <= cutoffMillis) {
            deque.removeFirst();
        }
    }

    private static long computeRetryAfterSeconds(Long oldestTimestamp, long windowMillis, long nowMillis) {
        if (oldestTimestamp == null) {
            return 1L;
        }
        long remainingMillis = (oldestTimestamp + windowMillis) - nowMillis;
        if (remainingMillis <= 0L) {
            return 1L;
        }
        return (remainingMillis + 999L) / 1000L;
    }

    private static String normalizeUsername(String username) {
        if (username == null || username.trim().isEmpty()) {
            throw new IllegalArgumentException("username must not be blank");
        }
        return username.trim().toLowerCase(java.util.Locale.ROOT);
    }

    public enum BlockReason {
        NONE,
        USER_PER_MINUTE,
        USER_PER_DAY,
        GLOBAL_PER_DAY
    }

    public static final class AcquireResult {
        private final boolean allowed;
        private final BlockReason reason;
        private final long retryAfterSeconds;

        private AcquireResult(boolean allowed, BlockReason reason, long retryAfterSeconds) {
            this.allowed = allowed;
            this.reason = reason;
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public static AcquireResult allowed() {
            return new AcquireResult(true, BlockReason.NONE, 0L);
        }

        public static AcquireResult blocked(BlockReason reason, long retryAfterSeconds) {
            return new AcquireResult(false, reason, Math.max(1L, retryAfterSeconds));
        }

        public boolean isAllowed() {
            return allowed;
        }

        public BlockReason getReason() {
            return reason;
        }

        public long getRetryAfterSeconds() {
            return retryAfterSeconds;
        }

        public String getUserMessage() {
            switch (reason) {
                case USER_PER_MINUTE:
                    return "Bạn đang gửi câu hỏi hơi nhanh. Vui lòng thử lại sau khoảng " + retryAfterSeconds + " giây.";
                case USER_PER_DAY:
                    return "Bạn đã dùng hết lượt hỏi Trợ lý AI trong hôm nay. Vui lòng quay lại sau.";
                case GLOBAL_PER_DAY:
                    return "Trợ lý AI đã đạt giới hạn phục vụ trong ngày. Vui lòng quay lại vào ngày mai.";
                default:
                    return "";
            }
        }
    }
}
