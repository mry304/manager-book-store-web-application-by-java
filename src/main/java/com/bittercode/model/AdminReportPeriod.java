package com.bittercode.model;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Chuẩn hóa kỳ lọc thống kê khớp với AdminStatisticsServlet (all, day, month, quarter, year)
 * và tự tính khoảng thời gian của kỳ liền trước để so sánh tăng trưởng.
 */
public final class AdminReportPeriod {

    private static final DateTimeFormatter VN_DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final String filterType;
    private final String filterValue;
    private final String label;
    private final Timestamp startInclusive;
    private final Timestamp endExclusive;
    private final String previousLabel;
    private final Timestamp previousStartInclusive;
    private final Timestamp previousEndExclusive;

    private AdminReportPeriod(String filterType, String filterValue, String label,
                              Timestamp startInclusive, Timestamp endExclusive,
                              String previousLabel, Timestamp previousStartInclusive, Timestamp previousEndExclusive) {
        this.filterType = filterType;
        this.filterValue = filterValue;
        this.label = label;
        this.startInclusive = startInclusive;
        this.endExclusive = endExclusive;
        this.previousLabel = previousLabel;
        this.previousStartInclusive = previousStartInclusive;
        this.previousEndExclusive = previousEndExclusive;
    }

    public static AdminReportPeriod resolve(String rawFilterType, String rawFilterValue) {
        return resolve(rawFilterType, rawFilterValue, LocalDate.now());
    }

    public static AdminReportPeriod resolve(String rawFilterType, String rawFilterValue, LocalDate today) {
        LocalDate baseDate = today != null ? today : LocalDate.now();
        String type = rawFilterType != null ? rawFilterType.trim().toLowerCase(Locale.ROOT) : "all";
        String val = rawFilterValue != null ? rawFilterValue.trim() : "";

        if ("day".equals(type)) {
            LocalDate date = baseDate;
            if (!val.isEmpty()) {
                try {
                    date = LocalDate.parse(val);
                } catch (Exception ignored) {
                    date = baseDate;
                }
            }
            LocalDate prev = date.minusDays(1);
            return new AdminReportPeriod(
                    "day",
                    date.toString(),
                    "Ngày " + date.format(VN_DATE_FMT),
                    Timestamp.valueOf(date.atStartOfDay()),
                    Timestamp.valueOf(date.plusDays(1).atStartOfDay()),
                    "Ngày " + prev.format(VN_DATE_FMT),
                    Timestamp.valueOf(prev.atStartOfDay()),
                    Timestamp.valueOf(date.atStartOfDay()));
        }

        if ("month".equals(type)) {
            int month = baseDate.getMonthValue();
            int year = baseDate.getYear();
            if (val.contains("-")) {
                String[] parts = val.split("-");
                if (parts.length >= 2) {
                    try {
                        int p0 = Integer.parseInt(parts[0].trim());
                        int p1 = Integer.parseInt(parts[1].trim());
                        if (parts[0].trim().length() == 4) {
                            year = p0;
                            month = p1;
                        } else {
                            month = p0;
                            year = p1;
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
            if (month < 1 || month > 12) {
                month = baseDate.getMonthValue();
            }
            if (year < 2000 || year > 2100) {
                year = baseDate.getYear();
            }
            YearMonth ym = YearMonth.of(year, month);
            YearMonth prevYm = ym.minusMonths(1);
            return new AdminReportPeriod(
                    "month",
                    String.format(Locale.US, "%d-%02d", year, month),
                    String.format(Locale.US, "Tháng %02d/%d", month, year),
                    Timestamp.valueOf(ym.atDay(1).atStartOfDay()),
                    Timestamp.valueOf(ym.plusMonths(1).atDay(1).atStartOfDay()),
                    String.format(Locale.US, "Tháng %02d/%d", prevYm.getMonthValue(), prevYm.getYear()),
                    Timestamp.valueOf(prevYm.atDay(1).atStartOfDay()),
                    Timestamp.valueOf(ym.atDay(1).atStartOfDay()));
        }

        if ("quarter".equals(type)) {
            int quarter = (baseDate.getMonthValue() - 1) / 3 + 1;
            int year = baseDate.getYear();
            if (val.contains("-")) {
                String[] parts = val.split("-");
                if (parts.length >= 2) {
                    try {
                        quarter = Integer.parseInt(parts[0].trim());
                        year = Integer.parseInt(parts[1].trim());
                    } catch (Exception ignored) {
                    }
                }
            }
            if (quarter < 1 || quarter > 4) {
                quarter = (baseDate.getMonthValue() - 1) / 3 + 1;
            }
            if (year < 2000 || year > 2100) {
                year = baseDate.getYear();
            }
            int startMonth = (quarter - 1) * 3 + 1;
            LocalDate startDate = LocalDate.of(year, startMonth, 1);
            LocalDate endDate = startDate.plusMonths(3);
            LocalDate prevStart = startDate.minusMonths(3);
            int prevQuarter = (prevStart.getMonthValue() - 1) / 3 + 1;
            return new AdminReportPeriod(
                    "quarter",
                    quarter + "-" + year,
                    "Quý " + quarter + "/" + year,
                    Timestamp.valueOf(startDate.atStartOfDay()),
                    Timestamp.valueOf(endDate.atStartOfDay()),
                    "Quý " + prevQuarter + "/" + prevStart.getYear(),
                    Timestamp.valueOf(prevStart.atStartOfDay()),
                    Timestamp.valueOf(startDate.atStartOfDay()));
        }

        if ("year".equals(type)) {
            int year = baseDate.getYear();
            if (!val.isEmpty()) {
                try {
                    year = Integer.parseInt(val);
                } catch (Exception ignored) {
                    year = baseDate.getYear();
                }
            }
            if (year < 2000 || year > 2100) {
                year = baseDate.getYear();
            }
            LocalDate startDate = LocalDate.of(year, 1, 1);
            LocalDate endDate = LocalDate.of(year + 1, 1, 1);
            LocalDate prevStart = LocalDate.of(year - 1, 1, 1);
            return new AdminReportPeriod(
                    "year",
                    String.valueOf(year),
                    "Năm " + year,
                    Timestamp.valueOf(startDate.atStartOfDay()),
                    Timestamp.valueOf(endDate.atStartOfDay()),
                    "Năm " + (year - 1),
                    Timestamp.valueOf(prevStart.atStartOfDay()),
                    Timestamp.valueOf(startDate.atStartOfDay()));
        }

        return new AdminReportPeriod("all", "", "Toàn bộ thời gian", null, null, null, null, null);
    }

    public boolean isAllTime() {
        return startInclusive == null || endExclusive == null;
    }

    public boolean hasPreviousPeriod() {
        return previousStartInclusive != null && previousEndExclusive != null;
    }

    public String getCacheKey() {
        return filterType + ":" + filterValue;
    }

    public String getFilterType() {
        return filterType;
    }

    public String getFilterValue() {
        return filterValue;
    }

    public String getLabel() {
        return label;
    }

    public Timestamp getStartInclusive() {
        return startInclusive != null ? new Timestamp(startInclusive.getTime()) : null;
    }

    public Timestamp getEndExclusive() {
        return endExclusive != null ? new Timestamp(endExclusive.getTime()) : null;
    }

    public String getPreviousLabel() {
        return previousLabel;
    }

    public Timestamp getPreviousStartInclusive() {
        return previousStartInclusive != null ? new Timestamp(previousStartInclusive.getTime()) : null;
    }

    public Timestamp getPreviousEndExclusive() {
        return previousEndExclusive != null ? new Timestamp(previousEndExclusive.getTime()) : null;
    }
}
