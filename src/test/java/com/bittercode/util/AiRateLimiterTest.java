package com.bittercode.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bittercode.util.AiRateLimiter.AcquireResult;
import com.bittercode.util.AiRateLimiter.BlockReason;

/**
 * Kiểm thử thuần cho AiRateLimiter với đồng hồ giả (không DB, không mạng).
 */
class AiRateLimiterTest {

    private static final class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant initial) {
            this.current = initial;
        }

        void advanceSeconds(long seconds) {
            this.current = this.current.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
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

    @Test
    @DisplayName("Giới hạn lượt/phút theo username và tự mở lại sau 60 giây")
    void testUserPerMinuteLimitAndRecovery() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-14T10:00:00Z"));
        AiRateLimiter limiter = new AiRateLimiter(2, 10, 50, clock);

        assertTrue(limiter.tryAcquire("alice").isAllowed());
        clock.advanceSeconds(10);
        assertTrue(limiter.tryAcquire("alice").isAllowed());

        clock.advanceSeconds(5);
        AcquireResult blocked = limiter.tryAcquire("alice");
        assertFalse(blocked.isAllowed());
        assertEquals(BlockReason.USER_PER_MINUTE, blocked.getReason());
        assertEquals(45L, blocked.getRetryAfterSeconds());

        // Sau đúng 45 giây nữa (tổng 60s kể từ lượt đầu) -> được phép lại
        clock.advanceSeconds(45);
        assertTrue(limiter.tryAcquire("alice").isAllowed());
    }

    @Test
    @DisplayName("Giới hạn lượt/ngày theo username và tự mở lại sau 24 giờ")
    void testUserPerDayLimitAndRecovery() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-14T00:00:00Z"));
        AiRateLimiter limiter = new AiRateLimiter(5, 3, 50, clock);

        assertTrue(limiter.tryAcquire("bob").isAllowed());
        clock.advanceSeconds(120);
        assertTrue(limiter.tryAcquire("bob").isAllowed());
        clock.advanceSeconds(120);
        assertTrue(limiter.tryAcquire("bob").isAllowed());

        clock.advanceSeconds(120);
        AcquireResult blocked = limiter.tryAcquire("bob");
        assertFalse(blocked.isAllowed());
        assertEquals(BlockReason.USER_PER_DAY, blocked.getReason());
        assertTrue(blocked.getRetryAfterSeconds() > 0);

        // Chuyển sang quá 24h kể từ lượt đầu
        clock.advanceSeconds(24L * 3600L);
        assertTrue(limiter.tryAcquire("bob").isAllowed());
    }

    @Test
    @DisplayName("Trần toàn hệ thống trong ngày chặn cả người dùng khác")
    void testGlobalPerDayLimit() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-14T08:00:00Z"));
        AiRateLimiter limiter = new AiRateLimiter(5, 10, 3, clock);

        assertTrue(limiter.tryAcquire("u1").isAllowed());
        assertTrue(limiter.tryAcquire("u2").isAllowed());
        assertTrue(limiter.tryAcquire("u3").isAllowed());

        AcquireResult blocked = limiter.tryAcquire("u4");
        assertFalse(blocked.isAllowed());
        assertEquals(BlockReason.GLOBAL_PER_DAY, blocked.getReason());
        assertTrue(blocked.getRetryAfterSeconds() > 0);
    }

    @Test
    @DisplayName("Dọn dữ liệu người dùng cũ quá 24 giờ để không phình bộ nhớ")
    void testCleanupRemovesExpiredUsers() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-14T08:00:00Z"));
        AiRateLimiter limiter = new AiRateLimiter(5, 10, 200, clock);

        for (int i = 0; i < 10; i++) {
            assertTrue(limiter.tryAcquire("user_" + i).isAllowed());
        }
        assertEquals(10, limiter.getTrackedUserCount());

        clock.advanceSeconds(24L * 3600L + 10L);
        limiter.cleanupExpired();
        assertEquals(0, limiter.getTrackedUserCount());
    }

    @Test
    @DisplayName("An toàn đa luồng khi nhiều luồng gọi tryAcquire đồng thời")
    void testThreadSafety() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-14T09:00:00Z"));
        AiRateLimiter limiter = new AiRateLimiter(5, 15, 80, clock);

        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger allowed = new AtomicInteger(0);

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    if (limiter.tryAcquire("concurrent_user").isAllowed()) {
                        allowed.incrementAndGet();
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }

        ready.await();
        start.countDown();
        done.await();
        pool.shutdownNow();

        assertEquals(5, allowed.get(), "Chỉ tối đa 5 luồng được vượt qua ngưỡng userPerMin=5");
    }
}
