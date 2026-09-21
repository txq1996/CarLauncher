# 构建与运行

> Code Wiki · 06 · 构建与运行方式

## 1. 环境要求

| 项 | 值 |
|----|----|
| JDK | 17 |
| Android SDK | compileSdk 34 / build-tools 36.0.0 |
| Gradle Wrapper | 8.13 |
| 根项目 | `Launcher37Kotlin`，单模块 `:app` |

## 2. 构建命令

```bat
:: Windows
gradlew.bat assembleRelease
```

```bash
# Linux / CI
chmod +x ./gradlew
./gradlew assembleRelease -PminifyRelease=true
```

产物：`app/build/outputs/apk/release/app-release.apk`

- **本地默认**：release 不混淆，便于调试。
- **CI 发布**：使用 `-PminifyRelease=true` 启用 R8 和资源压缩。

> 工程暂无测试源码（`app/src` 下只有 `main/`，不存在 `src/test`、`src/androidTest`），
> 因此没有可执行的单元测试任务；改动后以 `assembleRelease` 编译通过 + 真机回归为准。

> ⚠️ **开发注意**：需要 `keys/keystore.jks` 才能使用项目配置的 platform key 构建 release/debug；该文件应从受控渠道获取。

## 3. 安装与运行

```bat
adb install -r app\build\outputs\apk\release\app-release.apk
```

由于 `sharedUserId="android.uid.system"`，真实车机需以 platform key 签名并作为 system app 装入系统镜像，并配置对应的 privapp 权限白名单。安装后设置为默认 HOME 应用。

- 包名：`com.android.launcher37`
- 应用名：`CarLauncher`
- 入口：`LauncherActivity`（`HOME` + `LAUNCHER`）
- `:pip`：`PipService` 独立进程，用于持有 VirtualDisplay。

## 4. GitHub Actions 发布

工作流：`.github/workflows/release.yml`

| 触发 | 行为 |
|------|------|
| `push` 到 `main` | 构建 release APK，启用 R8，直接创建/替换 GitHub Releases 的 `latest` |
| `workflow_dispatch` | 手动构建并创建/替换 `latest` Release |

发布流程：

1. Checkout
2. JDK 17 + Android SDK / build-tools 36.0.0
3. `assembleRelease -PminifyRelease=true`
4. 从 APK 读取 `versionName/versionCode`
5. 删除已有 `latest` Release/tag
6. 直接将 APK 上传到新的 `latest` Release

工作流不使用 Actions Artifact，不执行独立的测试 Job，也不再维护单独的 build/release 两个 Job。

## 5. 版本号

- `versionCode`：构建时 Unix epoch 秒数，单调递增。
- `versionName`：北京时间 `YYYYMMDD`。
- 同一天多次构建时 `versionName` 相同，更新判断以 `versionCode` 为主。

## 6. 应用内更新

桌面 → 设置 → 通用 → **检查更新**。

- 自动检查：App 启动后 24h 节流一次。
- 手动检查：立即执行。
- 更新源：GitHub Releases 的 `latest`。
- 下载完成后通过 `PackageInstaller` session 安装；system app 环境下可静默安装。

## 7. 运行时的系统前提

| 能力 | 依赖 |
|------|------|
| VD 承载三方应用 | system uid + `INTERNAL_SYSTEM_WINDOW` 等系统权限 |
| 内存清理 | system uid + `forceStopPackageAsUser` |
| 静默安装 | system app / platform key + `PackageInstaller` |
| 车机 GPS 车速 IPC | 本机 `com.syu.ms` 服务（`com.syu.ms.toolkit`）；缺失时 `SpeedClient` 自动退避 |
| 导航数据 | 高德发布 `AUTONAVI_STANDARD_BROADCAST_SEND` 广播 |

## 8. 相关文档

- [01-overview 整体架构](01-overview.md)
- [02-modules 模块职责](02-modules.md)
- [03-package-structure 包结构](03-package-structure.md)
- [04-key-classes 关键类](04-key-classes.md)
- [05-dependencies 依赖关系](05-dependencies.md)
- [AGENTS.md](../../AGENTS.md)
