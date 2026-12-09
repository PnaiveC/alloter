# Android 原生版

使用 Kotlin、Android SDK 和原生 Views，支持 Android 8.0 及以上。签名 Release APK 的体积上限为 3,000,000 字节。

## 构建

使用 JDK 17 和 Android SDK Platform 36，在本目录运行 Gradle wrapper。

```powershell
.\gradlew.bat :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
```

在 macOS 或 Linux 上使用 `./gradlew`。Gradle 输出到 `app/build/outputs/apk/release/app-release.apk`。本次侧载交付包位于仓库根目录的 `artifacts/alloter-v1.1.0-android.apk`。

构建配置使用本机 Android 调试签名。覆盖安装 Flutter V1.0 需要使用与旧 APK 相同的签名私钥。本次交付包使用归档版的签名证书，版本号为 1.1.0（`versionCode=2`）。

- [数据兼容约定](../docs/DESIGN.md)
- [包体积与测试记录](../docs/TESTING.md)
- [Flutter V1.0 归档](../archive/flutter-v1.0/ARCHIVE.md)
