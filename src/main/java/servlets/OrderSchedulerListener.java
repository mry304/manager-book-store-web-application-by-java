package servlets;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;

import com.bittercode.service.ConsignmentService;
import com.bittercode.service.OrderService;
import com.bittercode.service.impl.ConsignmentServiceImpl;
import com.bittercode.service.impl.OrderServiceImpl;
import com.bittercode.util.ConsignmentEmailService;
import com.bittercode.util.EmailConfig;
import com.bittercode.util.OrderEmailService;

public class OrderSchedulerListener implements ServletContextListener {
    private static final Logger LOGGER = Logger.getLogger(OrderSchedulerListener.class.getName());

    private static final int SCHEDULER_POOL_SIZE = 3;

    private ScheduledExecutorService scheduler;
    private final OrderService orderService = new OrderServiceImpl();
    private final ConsignmentService consignmentService = new ConsignmentServiceImpl();

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        EmailConfig.initialize(sce.getServletContext().getRealPath("/"));
        AtomicInteger threadCounter = new AtomicInteger(1);
        scheduler = Executors.newScheduledThreadPool(SCHEDULER_POOL_SIZE, r -> {
            Thread t = new Thread(r, "BookStore-Scheduler-" + threadCounter.getAndIncrement());
            t.setDaemon(true);
            return t;
        });

        // Tác vụ 1: tự động hoàn thành đơn SHIPPING quá 3 ngày (lần đầu sau 1 phút, lặp mỗi 30 phút)
        scheduler.scheduleAtFixedRate(() -> {
            try {
                int count = orderService.checkAndAutoCompleteOrders();
                if (count > 0) {
                    LOGGER.info("[OrderScheduler] Auto-completed " + count + " shipping orders past 3 days.");
                }
            } catch (Throwable t) {
                LOGGER.log(Level.SEVERE, "[OrderScheduler] Error checking auto-complete orders", t);
            }
        }, 1, 30, TimeUnit.MINUTES);

        // Tác vụ 2: tự động từ chối các yêu cầu ký gửi NEED_MORE_INFO đã quá hạn bổ sung
        scheduler.scheduleAtFixedRate(() -> {
            try {
                int expiredCount = consignmentService.expireOverdueInfoRequests();
                if (expiredCount > 0) {
                    LOGGER.info("[OrderScheduler] Expired " + expiredCount + " overdue consignment info requests.");
                }
            } catch (Throwable t) {
                LOGGER.log(Level.SEVERE, "[OrderScheduler] Error expiring overdue consignment info requests", t);
            }
        }, 1, 30, TimeUnit.MINUTES);

        // Tác vụ 3: tự động hết hạn đơn PayOS PENDING quá hạn thanh toán (lần đầu sau 1 phút, lặp mỗi 5 phút)
        scheduler.scheduleAtFixedRate(() -> {
            try {
                int expiredPayOs = orderService.expireOverduePayOsOrders();
                if (expiredPayOs > 0) {
                    LOGGER.info("[OrderScheduler] Expired " + expiredPayOs + " overdue PayOS orders.");
                }
            } catch (Throwable t) {
                LOGGER.log(Level.SEVERE, "[OrderScheduler] Error expiring overdue PayOS orders", t);
            }
        }, 1, 5, TimeUnit.MINUTES);

        LOGGER.info("[OrderSchedulerListener] Scheduled tasks initialized (pool size=" + SCHEDULER_POOL_SIZE + ").");
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        if (scheduler != null && !scheduler.isShutdown()) {
            scheduler.shutdownNow();
            LOGGER.info("[OrderSchedulerListener] Scheduled tasks shut down.");
        }
        OrderEmailService.getInstance().shutdown();
        ConsignmentEmailService.getInstance().shutdown();
    }
}
