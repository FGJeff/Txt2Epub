# TXT 转 EPUB（安卓）

功能：导入 TXT（自动识别 UTF-8/GBK）→ 自动识别章节/卷 → 手动改章节（改名、拆分、合并、删除、改级别）→ 设置书名/作者/简介/封面 → 导出 EPUB 3（同时带 nav 与 toc.ncx）。

## 打包成 APK
1. 把本文件夹里的**全部内容**（包含隐藏文件夹 .github）上传到 GitHub 仓库根目录。
2. 打开仓库的 Actions 页面，等 “Build APK” 变成绿色勾（约 5~10 分钟）。
3. 点进这次运行，在页面底部 Artifacts 下载 Txt2Epub-apk，解压得到 APK，安装到手机。

## 如果 Actions 页面是空的（说明 .github 没传上去）
仓库页面点 Add file → Create new file，文件名输入 `.github/workflows/build.yml`，
把 `build-workflow-备份.yml` 的内容粘贴进去，点 Commit。
