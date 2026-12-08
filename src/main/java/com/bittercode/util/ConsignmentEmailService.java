package com.bittercode.util;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.mail.Authenticator;
import jakarta.mail.Message;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;

import com.bittercode.constant.BookCoinPolicy;
import com.bittercode.model.UsedBook;

/**
 * Dịch vụ gửi email bất đồng bộ cho các sự kiện duyệt / từ chối / yêu cầu bổ sung ký gửi.
 * Lỗi SMTP hoặc thiếu email người nhận chỉ ghi log, không ảnh hưởng luồng xử lý chính.
 */
public final class ConsignmentEmailService {
    private static final Logger LOGGER = Logger.getLogger(ConsignmentEmailService.class.getName());

    private static final ConsignmentEmailService INSTANCE = new ConsignmentEmailService();
    private final ExecutorService emailExecutor;

    private ConsignmentEmailService() {
        this.emailExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "Consignment-Email-Worker");
            thread.setDaemon(true);
            return thread;
        });
    }

    public static ConsignmentEmailService getInstance() {
        return INSTANCE;
    }

    public void sendApprovedEmail(UsedBook usedBook) {
        if (usedBook == null) {
            return;
        }
        String subject = "[BOOKS] Yêu cầu ký gửi #" + usedBook.getId() + " đã được duyệt";
        long expectedCoins = usedBook.getResalePrice() / BookCoinPolicy.CONSIGNMENT_REWARD_DIVISOR;
        String body = "<p>Yêu cầu ký gửi sách <strong>" + StoreUtil.escapeHtml(usedBook.getTitle())
                + "</strong> đã được quản trị viên duyệt và đưa lên kệ bán.</p>"
                + "<div class=\"info-box\">"
                + "<div><strong>Trạng thái:</strong> Đã duyệt (Đang bán)</div>"
                + "<div><strong>Mã sách trên kệ:</strong> " + StoreUtil.escapeHtml(usedBook.getBookBarcode()) + "</div>"
                + "<div><strong>Giá bán lại:</strong> " + formatMoney(usedBook.getResalePrice()) + "</div>"
                + "<div><strong>Book Coins dự kiến nhận khi đơn hoàn tất:</strong> "
                + NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN")).format(expectedCoins)
                + " Book Coins</div>"
                + "</div>";
        submit(usedBook, subject, buildEmailHtml("Ký gửi sách đã được duyệt", "#15803d", usedBook, body));
    }

    public void sendRejectedEmail(UsedBook usedBook) {
        if (usedBook == null) {
            return;
        }
        String subject = "[BOOKS] Yêu cầu ký gửi #" + usedBook.getId() + " không được duyệt";
        String reason = defaultIfBlank(usedBook.getReviewNote(), "Không đáp ứng tiêu chuẩn ký gửi hiện hành");
        String body = "<p>Rất tiếc, yêu cầu ký gửi sách <strong>" + StoreUtil.escapeHtml(usedBook.getTitle())
                + "</strong> đã bị từ chối.</p>"
                + "<div class=\"info-box warn\">"
                + "<div><strong>Trạng thái:</strong> Từ chối</div>"
                + "<div><strong>Lý do từ chối:</strong><br>" + StoreUtil.escapeHtml(reason) + "</div>"
                + "</div>";
        submit(usedBook, subject, buildEmailHtml("Thông báo từ chối ký gửi", "#c2413a", usedBook, body));
    }

    public void sendNeedMoreInfoEmail(UsedBook usedBook) {
        if (usedBook == null) {
            return;
        }
        String subject = "[BOOKS] Yêu cầu bổ sung thông tin ký gửi #" + usedBook.getId();
        String note = defaultIfBlank(usedBook.getReviewNote(), "Vui lòng kiểm tra và cập nhật lại thông tin sách");
        String deadlineText = usedBook.getInfoDeadline() != null
                ? new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.forLanguageTag("vi-VN"))
                        .format(usedBook.getInfoDeadline())
                : (BookCoinPolicy.INFO_RESPONSE_DEADLINE_DAYS + " ngày kể từ thời điểm yêu cầu");
        String body = "<p>Quản trị viên cần bạn bổ sung thêm thông tin cho yêu cầu ký gửi sách <strong>"
                + StoreUtil.escapeHtml(usedBook.getTitle()) + "</strong>.</p>"
                + "<div class=\"info-box warn\">"
                + "<div><strong>Trạng thái:</strong> Cần bổ sung thông tin</div>"
                + "<div><strong>Ghi chú của quản trị viên:</strong><br>" + StoreUtil.escapeHtml(note) + "</div>"
                + "<div><strong>Hạn bổ sung:</strong> " + StoreUtil.escapeHtml(deadlineText) + "</div>"
                + "</div>";
        submit(usedBook, subject, buildEmailHtml("Yêu cầu bổ sung thông tin ký gửi", "#b45309", usedBook, body));
    }

    public void shutdown() {
        emailExecutor.shutdownNow();
    }

    private void submit(UsedBook usedBook, String subject, String html) {
        if (usedBook == null) {
            return;
        }
        emailExecutor.submit(() -> {
            try {
                if (!EmailConfig.isConfigured()) {
                    LOGGER.warning("[ConsignmentEmail] SMTP is not configured; skipped email for consignment #"
                            + usedBook.getId());
                    return;
                }
                String recipient = resolveConsignorEmail(usedBook.getConsignorUsername());
                if (isBlank(recipient)) {
                    LOGGER.warning("[ConsignmentEmail] Consignor has no email for consignment #"
                            + usedBook.getId() + " (" + usedBook.getConsignorUsername() + ")");
                    return;
                }
                send(recipient, subject, html);
            } catch (Exception e) {
                LOGGER.log(Level.SEVERE, "[ConsignmentEmail] Could not send email for consignment #"
                        + usedBook.getId(), e);
            }
        });
    }

    private String resolveConsignorEmail(String username) {
        if (isBlank(username)) {
            return null;
        }
        try (Connection con = DBUtil.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT mailid FROM users WHERE username = ?")) {
            ps.setString(1, username.trim());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString("mailid") : null;
            }
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "[ConsignmentEmail] Error resolving consignor email", e);
            return null;
        }
    }

    private void send(String recipient, String subject, String html) throws Exception {
        String host = EmailConfig.get("SMTP_HOST", "");
        String port = EmailConfig.get("SMTP_PORT", "587");
        String username = EmailConfig.get("SMTP_USERNAME", "");
        String password = EmailConfig.get("SMTP_PASSWORD", "");
        String from = EmailConfig.get("SMTP_FROM", "");
        String fromName = EmailConfig.get("SMTP_FROM_NAME", "BOOKS");

        Properties properties = new Properties();
        properties.put("mail.smtp.host", host);
        properties.put("mail.smtp.port", port);
        properties.put("mail.smtp.auth", Boolean.toString(!isBlank(username)));
        properties.put("mail.smtp.starttls.enable", EmailConfig.get("SMTP_STARTTLS", "true"));
        properties.put("mail.smtp.connectiontimeout", "10000");
        properties.put("mail.smtp.timeout", "10000");
        properties.put("mail.smtp.writetimeout", "10000");

        Authenticator authenticator = isBlank(username) ? null : new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(username, password);
            }
        };

        Session session = Session.getInstance(properties, authenticator);
        MimeMessage message = new MimeMessage(session);
        message.setFrom(new InternetAddress(from, fromName, "UTF-8"));
        message.setRecipients(Message.RecipientType.TO, InternetAddress.parse(recipient.trim(), false));
        message.setSubject(subject, "UTF-8");

        MimeBodyPart htmlPart = new MimeBodyPart();
        htmlPart.setContent(html, "text/html; charset=UTF-8");
        MimeMultipart content = new MimeMultipart("alternative");
        content.addBodyPart(htmlPart);
        message.setContent(content);
        Transport.send(message);
    }

    private String buildEmailHtml(String heading, String accent, UsedBook usedBook, String bodyHtml) {
        String baseUrl = EmailConfig.get("APP_BASE_URL", "http://localhost:8080/onlinebookstore").replaceAll("/+$", "");
        String myConsignmentsUrl = baseUrl + "/my-consignments";
        return "<!doctype html><html lang=\"vi\"><head><meta charset=\"UTF-8\">"
                + "<style>"
                + "body{margin:0;background:#f7f2eb;color:#302b26;font-family:Arial,sans-serif}"
                + ".wrap{padding:24px 12px}.card{max-width:640px;margin:auto;background:#fff;border-radius:16px;overflow:hidden;box-shadow:0 8px 24px rgba(61,42,24,.12)}"
                + ".brand{padding:20px 28px;background:" + accent + ";color:#fff;font:700 24px Georgia,serif}"
                + ".body{padding:28px}.body h1{font:700 22px Georgia,serif;margin:0 0 12px}.body p{line-height:1.6;color:#5a4f45}"
                + ".info-box{margin:18px 0;padding:16px;border-radius:12px;background:#fffcf8;border:1px solid #eee3d6;line-height:1.7;font-size:14px}"
                + ".info-box.warn{border-left:4px solid " + accent + ";background:#fff9f5}"
                + ".btn-wrap{text-align:center;margin:24px 0 6px}"
                + ".btn{display:inline-block;padding:12px 22px;border-radius:999px;background:" + accent + ";color:#fff!important;font-weight:700;text-decoration:none}"
                + ".footer{padding:16px 28px;background:#faf6f0;color:#8a7d70;font-size:12px;text-align:center}"
                + "</style></head><body><div class=\"wrap\"><main class=\"card\">"
                + "<div class=\"brand\">BOOKS</div><div class=\"body\">"
                + "<h1>" + StoreUtil.escapeHtml(heading) + "</h1>"
                + "<p>Xin chào <strong>" + StoreUtil.escapeHtml(usedBook.getConsignorUsername()) + "</strong>,</p>"
                + bodyHtml
                + "<div class=\"btn-wrap\"><a class=\"btn\" href=\"" + StoreUtil.escapeHtml(myConsignmentsUrl)
                + "\">Xem yêu cầu ký gửi của tôi</a></div>"
                + "</div><footer class=\"footer\">Email tự động từ BOOKS. Vui lòng không trả lời email này.</footer>"
                + "</main></div></body></html>";
    }

    private String formatMoney(int amount) {
        return NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN")).format(amount) + " đ";
    }

    private String defaultIfBlank(String value, String fallback) {
        return isBlank(value) ? fallback : value.trim();
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
