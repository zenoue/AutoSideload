# AutoSideload (ASL)

App Android chọn file APK rồi cài qua **ADB chạy ngay trong máy** (không root, không Shizuku, không PC),
và mở được trên **Android Auto**. Phần ADB lấy từ [Claude-Code-Bridge-ADB](https://github.com/zenoue/Claude-Code-Bridge-ADB)
(libadb-android: ghép nối Gỡ lỗi không dây, cổng 5555 không cần Wi‑Fi).

## Vì sao cần ADB

Android Auto chỉ chạy app dùng Car App Library nếu app đó được cài từ nguồn tin cậy như Google Play;
tuỳ chọn "Nguồn không xác định" của Android Auto **không** áp dụng cho loại app này
([tài liệu Google](https://developer.android.com/training/cars/testing)).
ASL cài bằng `cmd package install -i com.android.vending` qua ADB, nên app được ghi nguồn cài là Google Play.

## Chức năng

- Chọn file `.apk`, `.apks`, `.xapk`, `.apkm` (không mã hoá), hoặc chọn cả thư mục chứa APK; mở file APK từ
  trình quản lý file → chọn ASL.
- Công tắc **Nguồn cài: Google Play** (mặc định bật).
- **Gán nguồn Play** cho app đã cài: cài lại chính app đó từ file APK của nó (`pm path`), giữ dữ liệu.
- **Cho ASL hiện trên Android Auto**: ASL tự cài lại chính nó với nguồn Play.
- Màn hình Android Auto: danh sách APK trong thư mục đã chọn, chạm để cài, xem tiến độ; tự nối lại ADB
  (cổng 5555 → cổng đã lưu → dò mDNS).

## Cách dùng

1. Cài APK từ mục Releases.
2. Trong ASL: ghép nối Gỡ lỗi không dây (Bước 1–2), rồi bấm **Bật ADB không cần Wi‑Fi** (trong xe thường không có Wi‑Fi;
   cổng 5555 giữ tới khi khởi động lại máy).
3. Bấm **Cho ASL hiện trên Android Auto**, chọn thư mục APK.
4. Android Auto → Cài đặt → chạm "Phiên bản" 10 lần → ⋮ → Cài đặt nhà phát triển → bật "Nguồn không xác định";
   Tuỳ chỉnh trình chạy → tích ASL.

## Phát triển

Kotlin, một module `app/`. Code, comment viết tiếng Anh; chuỗi giao diện viết `L.t("tiếng Việt", "English")`.

```bash
./gradlew assembleRelease   # ký bằng app/release.jks
```

Push lên `main` → workflow **Build APK** build và đăng release `v1.0.N`.
