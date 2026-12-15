package com.bittercode.model;

/**
 * Thông tin sách rút gọn phục vụ Trợ lý AI tư vấn sách.
 * description đã được làm sạch ký tự điều khiển và cắt tối đa 200 ký tự.
 */
public final class AssistantBookSummary {

    private final String barcode;
    private final String name;
    private final String author;
    private final String publisher;
    private final double price;
    private final String imageUrl;
    private final String description;

    public AssistantBookSummary(String barcode, String name, String author, String publisher,
                                double price, String imageUrl, String description) {
        this.barcode = barcode != null ? barcode : "";
        this.name = name != null ? name : "";
        this.author = author != null ? author : "";
        this.publisher = publisher != null ? publisher : "";
        this.price = price;
        this.imageUrl = imageUrl != null ? imageUrl : "";
        this.description = description != null ? description : "";
    }

    public String getBarcode() {
        return barcode;
    }

    public String getName() {
        return name;
    }

    public String getAuthor() {
        return author;
    }

    public String getPublisher() {
        return publisher;
    }

    public double getPrice() {
        return price;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public String getDescription() {
        return description;
    }
}
