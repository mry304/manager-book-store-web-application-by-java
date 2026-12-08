package servlets;

import java.io.PrintWriter;

/** Shared image controls for the seller's add and update book forms. */
final class BookImageForm {
    private BookImageForm() {
    }

    static void render(PrintWriter pw, String imageUrl, String contextPath, boolean allowClear) {
        pw.println("<style>");
        pw.println(".seller-book-image-editor{margin:4px 0 22px;padding:18px;border:1px solid #e2e8f0;border-radius:14px;background:#f8fafc}");
        pw.println(".seller-book-image-layout{display:grid;grid-template-columns:minmax(150px,190px) minmax(0,1fr);gap:20px;align-items:start}");
        pw.println(".seller-book-image-preview{min-height:240px;display:flex;align-items:center;justify-content:center;overflow:hidden;border:1px dashed #cbd5e1;border-radius:12px;background:#fff;color:#64748b;text-align:center}");
        pw.println(".seller-book-image-preview img{display:none;max-width:100%;max-height:280px;object-fit:contain}");
        pw.println(".seller-book-image-placeholder{padding:18px;font-size:.88rem;line-height:1.5}");
        pw.println(".seller-book-image-controls label{display:block;margin:0 0 7px;font-weight:650;color:#334155}");
        pw.println(".seller-book-image-controls input[type=file],.seller-book-image-controls input[type=text]{box-sizing:border-box;width:100%;padding:10px 12px;border:1px solid #cbd5e1;border-radius:9px;background:#fff;font:inherit}");
        pw.println(".seller-book-image-help{margin:7px 0 16px;color:#64748b;font-size:.82rem;line-height:1.5}");
        pw.println(".seller-book-image-or{margin:12px 0;color:#94a3b8;font-size:.78rem;font-weight:700;text-align:center;text-transform:uppercase;letter-spacing:.06em}");
        pw.println(".seller-book-image-status{min-height:20px;margin:8px 0 0;color:#64748b;font-size:.8rem;overflow-wrap:anywhere}");
        pw.println(".seller-book-image-clear{display:flex!important;gap:8px;align-items:flex-start;margin-top:14px!important;font-size:.86rem;font-weight:500!important;color:#475569!important}");
        pw.println(".seller-book-image-clear input{margin-top:3px}");
        pw.println("@media(max-width:560px){.seller-book-image-layout{grid-template-columns:1fr}.seller-book-image-preview{min-height:210px}.seller-book-image-preview img{max-height:250px}}");
        pw.println("</style>");

        pw.println("<section class=\"seller-book-image-editor\" data-context-path=\"" + escapeHtml(contextPath) + "\" aria-label=\"Ảnh bìa sách\">");
        pw.println("  <div class=\"seller-book-image-layout\">");
        pw.println("    <div>");
        pw.println("      <div class=\"seller-book-image-preview\">");
        pw.println("        <img id=\"bookImagePreview\" alt=\"Xem trước ảnh bìa sách\">");
        pw.println("        <div id=\"bookImagePlaceholder\" class=\"seller-book-image-placeholder\">Chưa có ảnh bìa.<br>Ảnh xem trước sẽ hiện ở đây.</div>");
        pw.println("      </div>");
        pw.println("      <div id=\"bookImageStatus\" class=\"seller-book-image-status\" aria-live=\"polite\">Chưa có ảnh bìa</div>");
        pw.println("    </div>");
        pw.println("    <div class=\"seller-book-image-controls\">");
        pw.println("      <label for=\"bookCoverFile\">Tải ảnh từ thiết bị</label>");
        pw.println("      <input type=\"file\" name=\"coverImage\" id=\"bookCoverFile\" accept=\"image/jpeg,image/png,image/webp\">");
        pw.println("      <p class=\"seller-book-image-help\">Chấp nhận JPG, PNG hoặc WEBP, tối đa 2 MB. Chọn ảnh mới sẽ thay ảnh đang dùng.</p>");
        pw.println("      <div class=\"seller-book-image-or\">Hoặc dùng liên kết ảnh</div>");
        pw.println("      <label for=\"bookImageUrl\">URL ảnh bìa</label>");
        pw.println("      <input type=\"text\" name=\"image_url\" id=\"bookImageUrl\" value=\"" + escapeHtml(imageUrl) + "\" placeholder=\"https://example.com/anh-bia.jpg\" autocomplete=\"url\">");
        pw.println("      <p class=\"seller-book-image-help\">Dán liên kết ảnh trực tiếp để xem trước. Nếu chọn tệp, ảnh tải lên sẽ được dùng thay cho URL.</p>");
        if (allowClear) {
            pw.println("      <label class=\"seller-book-image-clear\" for=\"clearBookImage\"><input type=\"checkbox\" name=\"clearImage\" id=\"clearBookImage\" value=\"true\">Gỡ ảnh bìa khi lưu thay đổi</label>");
        }
        pw.println("    </div>");
        pw.println("  </div>");
        pw.println("</section>");
        pw.println("<script>");
        pw.println("(function(){");
        pw.println("  var root=document.querySelector('.seller-book-image-editor'); if(!root)return;");
        pw.println("  var urlInput=root.querySelector('#bookImageUrl'), fileInput=root.querySelector('#bookCoverFile');");
        pw.println("  var preview=root.querySelector('#bookImagePreview'), placeholder=root.querySelector('#bookImagePlaceholder');");
        pw.println("  var status=root.querySelector('#bookImageStatus'), clearInput=root.querySelector('#clearBookImage');");
        pw.println("  var contextPath=root.getAttribute('data-context-path')||'', objectUrl='';");
        pw.println("  function releaseObjectUrl(){if(objectUrl){URL.revokeObjectURL(objectUrl);objectUrl='';}}");
        pw.println("  function resolveUrl(value){var url=(value||'').trim();if(!url)return '';if(/^https?:\\/\\//i.test(url)||url.charAt(0)==='/')return url;return contextPath+'/'+url.replace(/^\\/+/, '');}");
        pw.println("  function hidePreview(message){preview.style.display='none';preview.removeAttribute('src');placeholder.style.display='block';placeholder.textContent=message;status.textContent=message;}");
        pw.println("  function showPreview(src){if(!src){hidePreview('Chưa có ảnh bìa');return;}placeholder.textContent='Đang tải ảnh xem trước…';status.textContent='Đang tải ảnh xem trước…';placeholder.style.display='block';preview.style.display='none';preview.onload=function(){preview.style.display='block';placeholder.style.display='none';status.textContent='Ảnh bìa sẵn sàng';};preview.onerror=function(){hidePreview('Không tải được ảnh. Kiểm tra lại tệp hoặc URL.');};preview.src=src;}");
        pw.println("  function showUrlPreview(){showPreview(resolveUrl(urlInput.value));}");
        pw.println("  fileInput.addEventListener('change',function(){releaseObjectUrl();if(fileInput.files&&fileInput.files.length){if(clearInput)clearInput.checked=false;urlInput.disabled=true;objectUrl=URL.createObjectURL(fileInput.files[0]);showPreview(objectUrl);}else{urlInput.disabled=false;showUrlPreview();}});");
        pw.println("  urlInput.addEventListener('input',function(){releaseObjectUrl();fileInput.value='';urlInput.disabled=false;if(clearInput)clearInput.checked=false;showUrlPreview();});");
        pw.println("  if(clearInput)clearInput.addEventListener('change',function(){if(clearInput.checked){releaseObjectUrl();fileInput.value='';urlInput.value='';urlInput.disabled=false;hidePreview('Ảnh bìa sẽ được gỡ khi lưu');}else{showUrlPreview();}});");
        pw.println("  showUrlPreview();");
        pw.println("})();");
        pw.println("</script>");
    }

    private static String escapeHtml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
