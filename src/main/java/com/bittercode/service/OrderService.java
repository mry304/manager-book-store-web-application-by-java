package com.bittercode.service;

import java.util.List;
import com.bittercode.model.Cart;
import com.bittercode.model.Order;
import com.bittercode.model.StoreException;

public interface OrderService {

    public String createOrder(String username, List<Cart> cartItems, double totalAmount) throws StoreException;

    public String createOrder(String username, List<Cart> cartItems, double totalAmount,
                              String shippingEmail, String shippingAddress, String paymentMethod) throws StoreException;

    public String createOrder(String username, List<Cart> cartItems, double totalAmount,
                              String shippingEmail, String shippingAddress, String paymentMethod,
                              long coinsToUse) throws StoreException;

    public String createOrderWithCode(String username, List<Cart> cartItems, double totalAmount,
                                      String shippingEmail, String shippingAddress, String paymentMethod,
                                      long orderCode) throws StoreException;

    public String createOrderWithCode(String username, List<Cart> cartItems, double totalAmount,
                                      String shippingEmail, String shippingAddress, String paymentMethod,
                                      long orderCode, long coinsToUse) throws StoreException;

    public Order getOrderById(String orderId) throws StoreException;

    public Order getOrderByOrderCode(long orderCode) throws StoreException;

    public boolean confirmPaymentAndDeductStock(long orderCode) throws StoreException;

    public List<Order> getOrdersByUsername(String username) throws StoreException;

    public List<Order> getOrdersByUsername(String username, String statusFilter) throws StoreException;

    public List<Order> getOrdersByUsername(String username, String statusFilter, int page, int pageSize) throws StoreException;

    public int getOrderCountByUsername(String username, String statusFilter) throws StoreException;

    public List<Order> getAllOrders() throws StoreException;

    public List<Order> getAllOrders(String statusFilter) throws StoreException;

    public List<Order> getAllOrders(String statusFilter, int page, int pageSize) throws StoreException;

    public int getOrderCount(String statusFilter) throws StoreException;

    public List<Order> searchAllOrders(String statusFilter, String keyword, String dateFrom, String dateTo,
                                       int page, int pageSize) throws StoreException;

    public int getSearchOrderCount(String statusFilter, String keyword, String dateFrom, String dateTo) throws StoreException;

    public boolean cancelOrderByCustomer(String orderId, String username, String cancelReason) throws StoreException;

    public boolean cancelOrderBySystem(String orderId, String cancelReason) throws StoreException;

    public boolean completeOrderByCustomer(String orderId, String username) throws StoreException;

    public boolean updateOrderStatusBySeller(String orderId, String newStatus, String cancelReason) throws StoreException;

    public int checkAndAutoCompleteOrders() throws StoreException;

    public void saveGHNShippingInfo(String orderId, String receiverName, String receiverPhone,
                                    Integer toProvinceId, Integer toDistrictId, String toWardCode,
                                    double shippingFee) throws StoreException;

    public Order getOrderByGhnOrderCode(String ghnOrderCode) throws StoreException;

    public String createGHNOrderForSeller(String orderId) throws StoreException;

    public boolean updateOrderFromGHNWebhook(String ghnOrderCode, String ghnStatus,
                                             String eventTimeIso, String rawPayload) throws StoreException;

    public boolean expireSinglePayOsOrder(String orderId) throws StoreException;

    public int expireOverduePayOsOrders() throws StoreException;
}
