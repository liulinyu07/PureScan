# 简扫 PureScan（开源离线文档扫描 Android App）

基于 GitHub / Maven 成熟开源组件从零构建的**无广告、无水印、完全离线**的 Android 文档扫描应用，不依赖 Google Play 服务（国产安卓手机可直接安装使用）。

## v1.1.0 核心升级
- **实时绿色取景框（类扫描全能王体验）**：集成 Apache-2.0 **DocAligner (`lcnet100_h_e_bifpn_256_fp32.onnx`, 4.55 MB)** 神经网络四角检测模型 + **ONNX Runtime Android 1.20.0**，在 `CameraX ImageAnalysis` 预览流中实时锁定文档/证件四边并平滑追踪；新增左上角**水平仪**与**可选自动拍**开关。
- **滤镜大幅锐化重构**：彻底移除旧版破坏汉字笔画的 `medianBlur(3)` 与小核 RGB 除法，改为 **1/8 尺度平滑 LAB 光照归一化 + 安全暗部下限 + 对比度 LUT + `sigma=0.85` 精细微锐化**；黑白打印采用抗锯齿软阈值，杜绝发糊发灰和光晕。
- **高清大图预览**：预览切换为 `ARGB_8888`，JPEG 保存质量提升至 `95`，点击详情页图片支持**双指缩放 / 双击放大**（最高 4×）。

## 已实现功能

1. **实时取景框 + 自动 / 手动拖点切边 + 透视拉平**（DocAligner 神经网络检测为主，多通道 OpenCV 兜底；支持拖拽时角落放大镜精确对齐、自动重新识别、全图、旋转 90°）
2. **4 种清晰扫描滤镜**：原图、增亮清晰、黑白打印、灰度文档
3. **多页文档管理 & 导出**：支持单页 / 多页连续拍、相册批量导入、页面上移/下移排序、删除、重命名、单页/全文滤镜批量应用、导出高清 PDF / 保存至相册
4. **证件照 A4 拼图模式**：拍摄/导入身份证正反面，自动切边拉平后按 **ISO 7810 标准比例（85.6mm × 54mm）** 居中排布到 A4 纸
5. **离线中文 OCR & 双层可搜索 PDF**：内置 ML Kit 中文离线模型（静态打包进 APK，无需联网/GMS），支持单页/全文识别、复制、导出 TXT，以及用 PDFBox-Android 嵌入不可见透明中文文字层
6. **自动切边后文件夹打包 ZIP**：处理完的多页图片自动放入与文档同名的文件夹（`01_page.jpg`、`02_page.jpg`…，可选附带 `ocr_text.txt`），压缩为 `.zip` 保存至手机 `下载/PureScan/` 并支持一键分享到微信/QQ

## 使用的开源库

- **DocAligner LCNet100 (Apache-2.0)** + **ONNX Runtime Android 1.20.0**（实时神经网络文档四角检测）
- **CameraX 1.4.1**（相机预览、`ImageAnalysis` 实时分析与拍照）
- **OpenCV 4.10.0**（`org.opencv:opencv`：透视变换、LAB 光照归一化与锐化滤镜）
- **Google ML Kit Text Recognition Chinese 16.0.1**（离线中文 OCR 模型）
- **PDFBox-Android 2.0.27.0**（`com.tom-roush:pdfbox-android`：多页 PDF 与透明可搜索中文文字层）
- **Jetpack Compose + Material 3**（现代声明式 UI）

## 安装到手机

前往 [Releases 页面](https://github.com/liulinyu07/PureScan/releases) 下载最新 **`PureScan-debug.apk`** 发送到 Android 手机（微信/数据线/局域网传输），点击安装即可（首次安装需允许「安装未知应用」）。

## 本地重新编译

确保已安装 OpenJDK 17 与 Android SDK 35，在本目录执行：

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon
```

编译产物位于 `app\build\outputs\apk\debug\app-debug.apk`。
