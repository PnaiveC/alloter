# 道具分配助手 V1.0

每轮 8 天、3 种道具、共 120 份。填写玩家和领取额度，生成矩阵并确认保存。开启游戏浮窗后，点击悬浮球，按天和道具查询每组 5 人的名单。

## 安装和使用

- 在 Android 8.0 或更高版本上安装交付的 APK。该包供本地测试和侧载，使用调试证书签名。
- 首次打开会载入 PRD 示例。修改草稿会自动保存。通过「已保存」打开上次确认的方案。
- 保存方案后点击「开启游戏浮窗」，按系统提示允许在其他应用上层显示。返回应用后切换到游戏。拖动悬浮球或面板标题移动位置，点「−」收起，点「×」关闭。
- 浮窗适用于允许第三方叠加窗口的 Android 应用。部分游戏和系统页面会隐藏浮窗。首次进入目标游戏时请检查显示和交互效果。

## 从源代码构建

使用 Flutter 3.41.7、JDK 17 或兼容版本、Android SDK 36 和 NDK 27.0.12077973。只配置了 Android 交付目标。

```sh
flutter pub get
dart format --output=none --set-exit-if-changed lib test
flutter analyze
flutter test
flutter build apk --release
```

APK 默认输出到 `build/app/outputs/flutter-apk/app-release.apk`。本次交付包位于工作区的 `artifacts/alloter-v1.0.0-android.apk`。

- [产品需求](docs/PRD.md)
- [需求分析、技术设计与实施计划](docs/DESIGN.md)
- [实际测试记录](docs/TESTING.md)
