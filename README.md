# 墨线机

Android WebView 壳，内嵌网页版墨线机。

## 结构

```
app/src/main/assets/      网页（由 site.tgz.b64 解包）
app/src/main/java/        MainActivity + JS 桥
icon-src.jpg.b64          图标源图（2048×2048）
keystore.p12.b64          固定签名，CI 里还原
site.tgz.b64              网页打包
```

## 构建

推送到 `main` 自动触发，产物在 Actions → Artifacts。

包名 `com.moxianji.app`，minSdk 26，targetSdk 34。
