package com.bittercode.model;

import java.io.Serializable;
import java.time.LocalDateTime;

import com.bittercode.constant.BookCoinPolicy;

/**
 * Model đại diện một quyển sách trong tủ sách cá nhân / kho sách đã mua của khách (bảng bookshelf_items).
 */
public class BookshelfItem implements Serializable {
    private static final long serialVersionUID = 1L;

    private long id;
    private String username;
    private String bookBarcode;
    private String bookName;
    private String bookAuthor;
    private String bookImageUrl;
    private String bookStatus;
    private Long shelfId;
    private int position;
    private int progressPercent;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime addedAt;
    private LocalDateTime updatedAt;

    public BookshelfItem() {
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getBookBarcode() {
        return bookBarcode;
    }

    public void setBookBarcode(String bookBarcode) {
        this.bookBarcode = bookBarcode;
    }

    public String getBookName() {
        return bookName;
    }

    public void setBookName(String bookName) {
        this.bookName = bookName;
    }

    public String getBookAuthor() {
        return bookAuthor;
    }

    public void setBookAuthor(String bookAuthor) {
        this.bookAuthor = bookAuthor;
    }

    public String getBookImageUrl() {
        return bookImageUrl;
    }

    public void setBookImageUrl(String bookImageUrl) {
        this.bookImageUrl = bookImageUrl;
    }

    public String getBookStatus() {
        return bookStatus;
    }

    public void setBookStatus(String bookStatus) {
        this.bookStatus = bookStatus;
    }

    public Long getShelfId() {
        return shelfId;
    }

    public void setShelfId(Long shelfId) {
        this.shelfId = shelfId;
    }

    public int getPosition() {
        return position;
    }

    public void setPosition(int position) {
        this.position = position;
    }

    public int getProgressPercent() {
        return progressPercent;
    }

    public void setProgressPercent(int progressPercent) {
        this.progressPercent = progressPercent;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(LocalDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public LocalDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(LocalDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }

    public LocalDateTime getAddedAt() {
        return addedAt;
    }

    public void setAddedAt(LocalDateTime addedAt) {
        this.addedAt = addedAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public ReadingStatus getReadingStatus() {
        return ReadingStatus.fromProgress(this.progressPercent);
    }

    public boolean isConsigned() {
        return this.bookBarcode != null
                && this.bookBarcode.startsWith(BookCoinPolicy.CONSIGNMENT_BARCODE_PREFIX);
    }
}
