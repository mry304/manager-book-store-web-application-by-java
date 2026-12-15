package com.bittercode.service;

import com.bittercode.model.AdminAnalyticsSnapshot;
import com.bittercode.model.AdminReportPeriod;
import com.bittercode.model.StoreException;

/**
 * Dịch vụ tổng hợp số liệu kinh doanh & vận hành (chỉ đọc, không PII) cho Seller/Admin.
 */
public interface AdminAnalyticsService {

    AdminAnalyticsSnapshot collectSnapshot(AdminReportPeriod period) throws StoreException;

    default AdminAnalyticsSnapshot collectSnapshot(String filterType, String filterValue) throws StoreException {
        return collectSnapshot(AdminReportPeriod.resolve(filterType, filterValue));
    }
}
