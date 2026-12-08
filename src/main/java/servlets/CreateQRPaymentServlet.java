package servlets;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.bittercode.constant.BookCoinPolicy;
import com.bittercode.model.Cart;
import com.bittercode.model.Order;
import com.bittercode.model.StoreException;
import com.bittercode.model.UserRole;
import com.bittercode.service.OrderService;
import com.bittercode.service.impl.OrderServiceImpl;
import com.bittercode.util.GHNClient;
import com.bittercode.util.GHNConfig;
import com.bittercode.util.PayOSConfig;
import com.bittercode.util.StoreUtil;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.logging.Level;
import java.util.logging.Logger;
/**
 * Servlet tạo payment link VietQR qua PayOS REST API (direct HTTP call).
 * Không dùng PayOS SDK để tránh lỗi signature verification.
 */
public class CreateQRPaymentServlet extends HttpServlet {
    private static final Logger LOGGER = Logger.getLogger(CreateQRPaymentServlet.class.getName());

    private static final long serialVersionUID = 1L;

    private static final String PAYOS_API_URL = "https://api-merchant.payos.vn/v2/payment-requests";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OrderService orderService = new OrderServiceImpl();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        res.sendRedirect(req.getContextPath() + "/checkout");
    }

    @Override
    @SuppressWarnings("unchecked")
    protected void doPost(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        res.setContentType("text/html; charset=UTF-8");

        HttpSession session = req.getSession();
        if (!StoreUtil.isLoggedIn(UserRole.CUSTOMER, session)) {
            res.sendRedirect(req.getContextPath() + "/userlog");
            return;
        }

        String username = (String) session.getAttribute(UserRole.CUSTOMER.toString());
        if (username == null) username = "customer";

        List<Cart> cartItems = (List<Cart>) session.getAttribute("cartItems");
        if (cartItems == null || cartItems.isEmpty()) {
            res.sendRedirect(req.getContextPath() + "/cart");
            return;
        }

        // 1. Đọc thông tin giao hàng
        String fullName    = trim(req.getParameter("firstname"));
        String phone       = trim(req.getParameter("phone"));
        String email       = trim(req.getParameter("email"));
        String address     = trim(req.getParameter("address"));
        String ward        = trim(req.getParameter("ward"));
        String city        = trim(req.getParameter("city"));
        String state       = trim(req.getParameter("state"));
        String zip         = trim(req.getParameter("zip"));
        Integer toProvinceId = parsePositiveInt(req.getParameter("toProvinceId"));
        Integer toDistrictId = parsePositiveInt(req.getParameter("toDistrictId"));
        String toWardCode  = trim(req.getParameter("toWardCode"));

        if (fullName.length() < 2 || email.isEmpty() || address.length() < 5) {
            ConsignmentServletHelper.redirectToCheckoutWithError(req, res,
                    "Vui lòng điền đầy đủ họ tên, email và địa chỉ nhận hàng.");
            return;
        }

        String shippingAddress = address;
        if (!ward.isEmpty())  shippingAddress += ", " + ward;
        if (!state.isEmpty()) shippingAddress += ", " + state;
        if (!city.isEmpty())  shippingAddress += ", " + city;
        if (!zip.isEmpty())   shippingAddress += " (Mã bưu điện: " + zip + ")";

        // 2. Tính tổng tiền hàng từ giỏ (chưa trừ coin)
        double goodsTotal = 0.0;
        for (Cart c : cartItems) {
            goodsTotal += c.getBook().getPrice() * c.getQuantity();
        }

        // 3. Tạo orderCode duy nhất (số nguyên dương, không vượt quá 9007199254740991)
        long orderCode = (System.currentTimeMillis() / 1000L) * 1000L + (long)(Math.random() * 999);

        // 4. Tạo description (tối đa 25 ký tự, chỉ chữ và số)
        String description = "DH" + orderCode;
        if (description.length() > 25) description = description.substring(0, 25);

        String createdOrderId = null;
        try {
            long coinsToUse = ConsignmentServletHelper.parseCoinsToUse(req.getParameter("coinsToUse"));

            // 5. Lưu đơn hàng vào DB với trạng thái PENDING (server tự kiểm tra & trừ Book Coins nếu có)
            String orderId = orderService.createOrderWithCode(username, cartItems, goodsTotal,
                    email, shippingAddress, "Mã VietQR (PayOS)", orderCode, coinsToUse);
            createdOrderId = orderId;

            Order createdOrder = orderService.getOrderById(orderId);
            double totalAmount = createdOrder != null
                    ? createdOrder.getTotalAmount()
                    : Math.max(0.0, goodsTotal - coinsToUse);
            long coinsUsed = createdOrder != null ? createdOrder.getCoinsUsed() : coinsToUse;
            // PayOS yêu cầu tối thiểu 1.000 VND trên số tiền sau giảm
            int amountInt = Math.max(1000, (int) Math.round(totalAmount));

            double shippingFee = 0;
            if (toDistrictId != null && !toWardCode.isEmpty() && GHNConfig.isConfigured() && GHNConfig.isOriginConfigured()) {
                try {
                    int totalQty = cartItems.stream().mapToInt(c -> Math.max(1, c.getQuantity())).sum();
                    // Giá trị khai báo bảo hiểm GHN dùng tổng tiền hàng TRƯỚC khi giảm Book Coins
                    shippingFee = GHNClient.calculateFee(toDistrictId, toWardCode,
                            Math.max(500, totalQty * 500), (int) Math.round(goodsTotal)).total;
                } catch (Exception ignored) {}
            }
            orderService.saveGHNShippingInfo(orderId, fullName, phone, toProvinceId, toDistrictId, toWardCode, shippingFee);

            String returnUrl = PayOSConfig.getReturnUrl() + "?orderCode=" + orderCode;
            String cancelUrl = PayOSConfig.getCancelUrl() + "?orderCode=" + orderCode + "&cancel=true";

            String qrCode       = null;
            String checkoutUrl  = null;
            String accountNumber = "";
            String accountName  = "";
            String bin          = "";

            // 6. Gọi PayOS REST API trực tiếp (không qua SDK để tránh lỗi checksum)
            if (PayOSConfig.isConfigured()) {
                HttpURLConnection conn = null;
                try {
                    String itemsJson = buildPayOsItemsJson(orderId, coinsUsed, amountInt, cartItems);

                    // Tính chữ ký HMAC-SHA256 (bắt buộc khi gọi API trực tiếp)
                    // PayOS ký theo thứ tự alphabet: amount, cancelUrl, description, orderCode, returnUrl
                    String signatureData = "amount=" + amountInt
                            + "&cancelUrl=" + cancelUrl
                            + "&description=" + description
                            + "&orderCode=" + orderCode
                            + "&returnUrl=" + returnUrl;
                    String signature = hmacSHA256(signatureData, PayOSConfig.getChecksumKey());
                    long expiredAt = (System.currentTimeMillis() / 1000L)
                            + (BookCoinPolicy.PAYMENT_EXPIRY_MINUTES * 60L);

                    String jsonBody = "{"
                            + "\"orderCode\":" + orderCode + ","
                            + "\"amount\":" + amountInt + ","
                            + "\"description\":\"" + escapeJson(description) + "\","
                            + "\"buyerName\":\"" + escapeJson(fullName) + "\","
                            + "\"buyerEmail\":\"" + escapeJson(email) + "\","
                            + "\"items\":" + itemsJson + ","
                            + "\"expiredAt\":" + expiredAt + ","
                            + "\"returnUrl\":\"" + escapeJson(returnUrl) + "\","
                            + "\"cancelUrl\":\"" + escapeJson(cancelUrl) + "\","
                            + "\"signature\":\"" + signature + "\""
                            + "}";

                    // Gửi HTTP POST
                    URL url = new URL(PAYOS_API_URL);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("Content-Type", "application/json");
                    conn.setRequestProperty("x-client-id", PayOSConfig.getClientId());
                    conn.setRequestProperty("x-api-key", PayOSConfig.getApiKey());
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(15000);
                    conn.setDoOutput(true);

                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                    }

                    int httpCode = conn.getResponseCode();
                    InputStream is = (httpCode >= 200 && httpCode < 300)
                            ? conn.getInputStream() : conn.getErrorStream();
                    String rawResponse = (is != null) ? new String(is.readAllBytes(), StandardCharsets.UTF_8) : "";

                    // Parse JSON response
                    JsonNode root = MAPPER.readTree(rawResponse);
                    String code = root.path("code").asText("");

                    if ("00".equals(code)) {
                        JsonNode data = root.path("data");
                        checkoutUrl   = data.path("checkoutUrl").asText(null);
                        qrCode        = data.path("qrCode").asText(null);
                        accountNumber = data.path("accountNumber").asText("");
                        accountName   = data.path("accountName").asText("");
                        bin           = data.path("bin").asText("");
                        if (qrCode == null || qrCode.trim().isEmpty()) {
                            throw new StoreException("PayOS không trả về mã QR thanh toán.");
                        }
                    } else {
                        String desc2 = root.path("desc").asText("unknown");
                        LOGGER.warning("[PayOS-DIRECT] API Error code=" + code + " desc=" + desc2);
                        throw new StoreException("Không tạo được liên kết thanh toán PayOS (" + desc2 + ").");
                    }
                } catch (StoreException se) {
                    throw se;
                } catch (Exception apiEx) {
                    LOGGER.log(Level.WARNING, "[PayOS-DIRECT] Exception calling PayOS API", apiEx);
                    throw new StoreException("Không tạo được liên kết thanh toán PayOS, vui lòng thử lại sau.");
                } finally {
                    if (conn != null) {
                        conn.disconnect();
                    }
                }
            }

            // 7. Fallback chỉ dùng khi PayOS chưa cấu hình trong môi trường dev
            if (qrCode == null || qrCode.trim().isEmpty()) {
                LOGGER.warning("[PayOS-DIRECT] PayOS chưa cấu hình — dùng VietQR tĩnh.");
                String defaultBankBin   = "970422"; // MB Bank
                String defaultAccountNo = "0888999888";
                String defaultAccName   = "CONG TY SACH BOOKS";
                String encodedDesc = URLEncoder.encode(description, StandardCharsets.UTF_8);
                qrCode = "https://img.vietqr.io/image/" + defaultBankBin + "-" + defaultAccountNo
                        + "-compact2.png?amount=" + amountInt
                        + "&addInfo=" + encodedDesc
                        + "&accountName=" + URLEncoder.encode(defaultAccName, StandardCharsets.UTF_8);
                accountNumber = defaultAccountNo;
                accountName   = defaultAccName;
                bin           = defaultBankBin;
            }

            // Chỉ xóa giỏ hàng SAU KHI đã tạo liên kết thanh toán thành công
            StoreUtil.clearUserCart(session, username);

            req.setAttribute("orderCode",       orderCode);
            req.setAttribute("orderId",         orderId);
            req.setAttribute("goodsTotal",      goodsTotal);
            req.setAttribute("coinsUsed",       coinsUsed);
            req.setAttribute("totalAmount",     totalAmount);
            req.setAttribute("qrCode",          qrCode);
            req.setAttribute("checkoutUrl",     checkoutUrl);
            req.setAttribute("accountNumber",   accountNumber);
            req.setAttribute("accountName",     accountName);
            req.setAttribute("bin",             bin);
            req.setAttribute("description",     description);
            req.setAttribute("shippingEmail",   email);
            req.setAttribute("shippingAddress", shippingAddress);

            RequestDispatcher rd = req.getRequestDispatcher("payment-checkout.jsp");
            rd.forward(req, res);

        } catch (StoreException se) {
            cancelOrphanOrderQuietly(createdOrderId);
            LOGGER.log(Level.WARNING, "CreateQRPayment blocked code=" + se.getErrorCode() + ": " + se.getErrorMessage());
            ConsignmentServletHelper.redirectToCheckoutWithError(req, res, se.getErrorMessage());
        } catch (Exception e) {
            cancelOrphanOrderQuietly(createdOrderId);
            LOGGER.log(Level.SEVERE, e.getMessage(), e);
            ConsignmentServletHelper.redirectToCheckoutWithError(req, res,
                    "Không tạo được liên kết thanh toán, vui lòng thử lại sau.");
        }
    }

    private void cancelOrphanOrderQuietly(String orderId) {
        if (orderId == null || orderId.trim().isEmpty()) {
            return;
        }
        try {
            orderService.cancelOrderBySystem(orderId, "Không tạo được liên kết thanh toán");
        } catch (Exception cancelEx) {
            LOGGER.log(Level.SEVERE, "Failed to cancel orphan PayOS order " + orderId, cancelEx);
        }
    }

    /**
     * Xây dựng mảng JSON items gửi PayOS.
     * Khi đơn dùng Book Coins (> 0), gom thành đúng 1 dòng tổng để khớp số tiền amount sau giảm.
     */
    public static String buildPayOsItemsJson(String orderId, long coinsUsed, int amountInt, List<Cart> cartItems) {
        StringBuilder itemsJson = new StringBuilder("[");
        if (coinsUsed > 0) {
            itemsJson.append("{")
                    .append("\"name\":\"").append(escapeJson("Đơn hàng " + (orderId != null ? orderId : ""))).append("\",")
                    .append("\"quantity\":1,")
                    .append("\"price\":").append(amountInt)
                    .append("}");
        } else if (cartItems != null) {
            for (int i = 0; i < cartItems.size(); i++) {
                Cart c = cartItems.get(i);
                if (i > 0) itemsJson.append(",");
                itemsJson.append("{")
                        .append("\"name\":\"").append(escapeJson(c.getBook().getName())).append("\",")
                        .append("\"quantity\":").append(c.getQuantity()).append(",")
                        .append("\"price\":").append((int) Math.round(c.getBook().getPrice()))
                        .append("}");
            }
        }
        itemsJson.append("]");
        return itemsJson.toString();
    }

    private String trim(String value) {
        return value == null ? "" : value.trim();
    }

    /** Escape ký tự đặc biệt trong JSON string */
    private static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    /**
     * Tính HMAC-SHA256 signature theo yêu cầu của PayOS REST API.
     * PayOS dùng chữ ký này để xác thực rằng request đến từ merchant hợp lệ.
     */
    private String hmacSHA256(String data, String key) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        SecretKeySpec secretKey = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        mac.init(secretKey);
        byte[] hash = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : hash) {
            String h = Integer.toHexString(0xff & b);
            if (h.length() == 1) hex.append('0');
            hex.append(h);
        }
        return hex.toString();
    }

    private Integer parsePositiveInt(String value) {
        if (value == null || value.trim().isEmpty()) return null;
        try {
            int parsed = Integer.parseInt(value.trim());
            return parsed > 0 ? parsed : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
