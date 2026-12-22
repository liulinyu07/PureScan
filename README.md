# 简扫 PureScan（融合 FairScan 开源核心的离线文档扫描 Android App）

本项目基于并融合了 GitHub 上成熟活跃的开源文档扫描仪 **[pynicolas/FairScan](https://github.com/pynicolas/FairScan)**（1160+ Stars，GPL-3.0）的完整检测、透视矫正与图像增强管线，并结合离线中文 OCR、双层可搜索 PDF、身份证 A4 拼图和文件夹一键打包 ZIP，**无广告、无水印、无需联网或 Google Play 服务**。

## v1.2.0 融合升级（针对速度、防抖与滤镜效果全面重构）
- **极速实时文档检测（Google LiteRT 1.4.1 + FairScan 分割模型）**：
  - 集成 `fairscan-segmentation-model.tflite`（`v1.2.0`，4.92 MB，4 线程 + XNNPACK 加速 + 预分配 Direct ByteBuffer 零内存抖动）
  - `ImageAnalysis` 降为专用 `640×480` 流，**不再旋转整张 Bitmap**（仅旋转输出 4 个角点坐标），大幅降低每帧耗时
- **手抖不丢框（ContourOrientation + LiveQuadTracker）**：
  - 复用 FairScan 的**轮廓方向直线拟合求交**（`ContourOrientation.kt`）+ 实时模式 `minAreaRect` 兜底，手指或轻微虚焦遮挡单边时仍能锁定纸张
  - 新增 `LiveQuadTracker`：连续 2 帧防误锁、**短暂抖动/虚焦 750ms 保框不闪断**、60fps `withFrameNanos` 自适应平滑插值
  - 支持**点击屏幕对焦**、左上角**水平仪**、**补光灯常亮**与可选**自动拍**
- **专业级扫描滤镜（直接融合 FairScan `org.fairscan.imageprocessing`）**：
  - **彩色增强**：色度保护直方图白平衡（`WhiteBalance.kt`）+ 3 尺度对数 **Retinex** LAB 光照拉平 + 0.1%/99.5% 对比度恢复
  - **黑白文档**：2 尺度 Retinex + **Sauvola** 局部阈值 + `flatFill`/`capturedFill` 深色实心区域保护 + `fillHoles`/`removeSpecks` 去噪
  - **灰度增强**：2 尺度 Retinex + `exp()` 淡字恢复 + 直方图众数拉白 + 保边双边滤波（`bilateralFilter`）
  - **3D 投影比例矫正**：融合 FairScan `Perspective.kt` 灭点 3D 长宽比还原并自动吸附 A4 / Letter / A5 标准比例

## 完整功能列表
1. 极速实时青绿取景框 + 手抖保框 + 手动拖点切边（带角落放大镜）+ 3D 透视拉平
2. 4 种扫描滤镜：原图、彩色增强、黑白文档、灰度增强
3. 多页文档管理：单页 / 多页连续拍、相册批量导入、排序、删除、重命名、高清双指缩放预览
4. 证件照 A4 拼图（ISO 7810 标准比例 `85.6mm × 54mm` 居中排版）
5. 离线中文 OCR（ML Kit `text-recognition-chinese` 静态打包模型）与双层可搜索中文 PDF（PDFBox-Android）
6. 自动切边后放入同名文件夹并打包 `.zip` 压缩包（可选附带 `ocr_text.txt`），保存至 `下载/PureScan/` 并支持一键分享

## 开源致谢与许可
本项目以 **GNU General Public License v3.0 (GPL-3.0)** 开源发布（见根目录 [LICENSE](LICENSE)）：
- **[pynicolas/FairScan](https://github.com/pynicolas/FairScan)** & **[fairscan-segmentation-model](https://github.com/pynicolas/fairscan-segmentation-model)**（GPL-3.0）：文档分割模型、轮廓方向检测、3D 透视比例估算、Retinex/白平衡/Sauvola 增强管线
- **Google LiteRT 1.4.1**、**OpenCV 4.10.0**、**CameraX 1.4.1**
- **Google ML Kit Text Recognition Chinese 16.0.1**、**PDFBox-Android 2.0.27.0**

## 下载安装
前往 [Releases 页面](https://github.com/liulinyu07/PureScan/releases) 下载最新 **`PureScan-debug.apk`** 发送到 Android 8.0+（`arm64-v8a`）手机安装即可。

## 本地编译
```powershell
.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon
```
