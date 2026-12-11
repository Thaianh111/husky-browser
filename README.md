# Husky Browser 🐺

Trình duyệt Android riêng của **Võ Thái Anh — VTA Studio**, chạy lõi Firefox (GeckoView).

## Tính năng
- Vuốt video (mọi trang web, kể cả player trong iframe):
  - Vuốt ngang: tua tới / lùi
  - Vuốt dọc nửa phải: âm lượng máy
  - Vuốt dọc nửa trái: độ sáng màn hình
  - Chạm đúp trái / phải: lùi / tới 10 giây (cộng dồn)
  - Nhấn giữ: tua nhanh 2×
- Toàn màn hình tự xoay ngang, giữ màn hình sáng
- Thanh nút dưới: Lùi, Tới, Chặn quảng cáo (uBlock Origin), DNS 1.1.1.1, Tab, Thoát
- Nhiều tab, chế độ máy tính, chặn trình theo dõi (Strict), tải file

## Build
GitHub Actions tự build mỗi lần đẩy code lên `main`. File APK nằm ở mục **Releases**.
Số phiên bản sửa trong `gradle.properties` (`huskyVersionName`, `huskyVersionCode`).

Firefox và GeckoView là của Mozilla (MPL 2.0). Husky Browser không liên kết với Mozilla.
