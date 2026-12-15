package com.bittercode.model;

/**
 * Thẻ sách đã kiểm chứng từ CSDL để hiển thị kèm lời tư vấn của Trợ lý AI.
 * Tên, tác giả, giá, ảnh và đường dẫn chi tiết đều lấy từ dữ liệu thật trong CSDL.
 */
public final class BookCard {

    private final String barcode;
    private final String name;
    private final String author;
    private final double price;
    private final String imageUrl;
    private final String detailUrl;

    public BookCard(String barcode, String name, String author, double price, String imageUrl, String detailUrl) {
        this.barcode = barcode != null ? barcode : "";
        this.name = name != null ? name : "";
        this.author = author != null ? author : "";
        this.price = price;
        this.imageUrl = imageUrl != null ? imageUrl : "";
        this.detailUrl = detailUrl != null ? detailUrl : "";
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

    public double getPrice() {
        return price;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public String getDetailUrl() {
        return detailUrl;
    }
}
