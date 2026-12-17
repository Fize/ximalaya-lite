# 应用内自动更新方案

状态：P1、P2 已在 `feat/auto-update` 分支实现（2026-12-17），尚未发布

## 实现说明（与下文草案的差异）

- 设置存在 SharedPreferences（`updates`），没有用 DataStore：后台任务和界面同步读取更简单。
- 第 7 节待定项暂定：自动更新默认开；不发系统通知（后台下载完成后，下次打开应用时用 Snackbar 提示）；安装由用户点按触发，Android 12+ 设置了 `USER_ACTION_NOT_REQUIRED`，是否免确认由系统决定；不预留镜像地址。
- 没有调用 `setRequestUpdateOwnership`（需要额外权限，收益不明确）。
- 用户点「下载并安装」时忽略「仅 Wi-Fi」，下载完成后自动进入安装。
- debug 构建默认关闭更新器；本地测试用 `-Pshixi.updates=true -Pshixi.updateApi=http://10.0.2.2:8765/releases`，debug 的网络安全配置只对 10.0.2.2 / localhost 放行明文 HTTP。
- 发布时需要把 workflow 产出的 `update.json` 和 APK、`SHA256SUMS` 一起上传到 Release。

## 1. 目标

- 从 GitHub Release（`Fize/ximalaya-lite`，公开仓库）检查、下载、安装新版本。
- 区分两个更新渠道：正式版只收正式 Release；测试版同时收测试版（pre-release）和正式版，取最新的一个。
- 用户可以在设置里开关自动更新；关掉之后仍然可以手动「检查更新」。
- 安装前先校验签名，不再出现「签名冲突，安装失败」。

## 2. 现状与约束

| 现状 | 对方案的影响 |
|---|---|
| `versionName` 不单调：`0.3.6-beta`（code 12）之后是 `0.3.0`（code 13） | **只用 `versionCode` 比较新旧**，`versionName` 只用来展示 |
| `versionCode` 单调递增（12 → 13 → 14 → … → 16），测试版和正式版共用一条序列 | 两个渠道可以直接比大小；以后发版必须继续保持严格递增 |
| Release 资产只有 `ximalaya-lite-X.apk` 和 `SHA256SUMS`，里面没有 `versionCode` | 发布时**新增一个 `update.json` 资产**，客户端不用下载 APK 就能判断版本 |
| 测试版是 GitHub pre-release，正式版不是 | 直接用 `prerelease` 字段区分渠道 |
| 仓库公开 | 客户端不需要 token。未认证请求每个 IP 每小时限 60 次，带 ETag 的 304 响应不计入限额 |
| release workflow 只产出 artifact，tag 和 Release 都是手动 `gh release create` | 在 workflow 里生成 `update.json`，手动发布时一起上传 |
| 签名密钥只在 CI 的 secrets 里；本机构建的是 debug 签名 | debug 包**不启用更新器**；客户端安装前比对签名证书 |
| 已经装了 0.3.2 的用户手机上还没有更新器 | 带更新器的第一个版本需要用户手动安装一次，之后才能自动更新 |
| JSON 用的是 `org.json`；偏好存储已经有 DataStore；网络用 OkHttp | 复用这些，只新增 WorkManager 一个依赖 |

## 3. 发布端改动

### 3.1 `update.json`（每个 Release 一份）

```json
{
  "schema": 1,
  "versionCode": 17,
  "versionName": "0.3.3-beta",
  "channel": "beta",
  "apk": "ximalaya-lite-0.3.3-beta.apk",
  "size": 29654321,
  "sha256": "…",
  "signerSha256": "…",
  "minSdk": 26
}
```

- workflow 在签名之后生成它：`versionCode`、`versionName` 和 `minSdk` 从构建结果读取；`signerSha256` 取 `apksigner verify --print-certs` 输出里的证书 SHA-256。
- 上传到 artifact，手动执行 `gh release create` 时和 APK、`SHA256SUMS` 一起上传。
- 更新说明不放进 `update.json`，客户端直接读 Release 正文（body），所以 Release 说明要继续写给用户看。

### 3.2 发版规则（写进 release 流程）

- `versionCode` 在两个渠道之间严格递增。测试版转正式版时，也要用新的 `versionCode` 重新构建。
- 正式版 Release 不要标 pre-release，测试版一定要标。
- 没有 `update.json` 的 Release，客户端一律忽略。历史版本不需要补。

## 4. 客户端设计

### 4.1 选择要更新到哪个版本

1. 请求 `GET https://api.github.com/repos/Fize/ximalaya-lite/releases?per_page=20`，带 `If-None-Match`（ETag 存在 DataStore 里）。
2. 过滤掉草稿（draft）；正式版渠道再过滤掉 `prerelease == true` 的 Release。
3. 只看带 `update.json` 资产的 Release：下载 `update.json`，并检查它的 `channel` 和 Release 的 `prerelease` 标记是否一致。
4. 在 `versionCode > 当前 versionCode`、`minSdk <= 设备 SDK` 的候选里，取 `versionCode` 最大的一个。
5. 用户选了「忽略此版本」的，跳过对应的 `versionCode`。

**切换渠道与降级**：从测试版切到正式版时，如果当前 `versionCode` 比最新正式版还大，就不更新。设置页显示「当前测试版比最新正式版新，等正式版超过后会自动切回」。Android 不允许不卸载直接降级，所以不提供降级。

### 4.2 下载与校验

- 用 OkHttp 下载到 `cacheDir/updates/`，支持 `Range` 断点续传。「仅 Wi-Fi 下载」打开时，只在不计流量的网络上下载。
- 下载完按顺序校验，任何一步失败都删掉文件并报错：
  1. 文件大小和 SHA-256 与 `update.json` 一致，也与 `SHA256SUMS` 一致；
  2. 用 `getPackageArchiveInfo` 读 APK 的包名，必须是 `com.shixi.client`，`versionCode` 必须和 `update.json` 一致；
  3. APK 的签名证书（`GET_SIGNING_CERTIFICATES`）必须和**当前已安装应用的证书**一致。这一步就是用来拦截这次遇到的签名冲突：不一致时不安装，提示「安装包签名与当前应用不一致」。

### 4.3 安装

- 新增 `REQUEST_INSTALL_PACKAGES` 权限。第一次安装时，如果 `canRequestPackageInstalls()` 为 false，引导用户去系统设置里打开「允许安装未知应用」。
- 用 `PackageInstaller` session 安装，用 `BroadcastReceiver` 接收安装结果。
- Android 12 及以上设置 `setRequireUserAction(USER_ACTION_NOT_REQUIRED)`；Android 14 及以上再加 `setRequestUpdateOwnership(true)`：
  - 第一次自更新必须由用户点确认，因为最初安装这个应用的是浏览器或文件管理器，不是它自己；
  - 之后应用自己成为安装来源，系统可能允许不弹确认直接更新。
  - 是否真的免确认由系统决定，方案里按「可能需要确认」处理。
- **正在播放时不自动安装**：安装会结束进程、中断播放。下载好后先等待，满足以下任一条件再提示或安装：播放暂停或停止、应用回到前台且没在播放、用户点「立即安装」。

### 4.4 调度

- 自动更新打开时，用 WorkManager 每 24 小时检查一次（要求有网络）。冷启动时也检查一次，但距离上次检查不到 6 小时就跳过。
- 发现新版本时：如果设置允许，在后台下载；下载完成后，在应用里显示一条横幅（「新版本 0.3.3 已就绪，立即安装」）。
- 系统通知是可选的：Android 13 及以上要新增 `POST_NOTIFICATIONS` 权限并向用户申请，见第 7 节的待定项。
- 自动更新关闭时，取消所有后台任务，只保留手动检查。

### 4.5 设置页：新增「应用更新」分组

| 设置项 | 默认值 | 说明 |
|---|---|---|
| 自动更新 | 开 | 后台检查和下载；关闭后只能手动检查 |
| 更新渠道 | 和当前安装的包一致（`-beta` 版本默认测试版） | 正式版 / 测试版 |
| 仅 Wi-Fi 下载 | 开 | 关闭后用移动数据也会下载 |
| 检查更新 | — | 显示当前版本和状态：已是最新 / 发现 X / 下载中 N% / 可安装 / 失败原因 |

点「发现 X」会打开一个底部弹层，显示版本号、Release 说明和大小，提供「下载并安装」和「忽略此版本」两个按钮。

### 4.6 代码结构

| 文件 | 职责 |
|---|---|
| `UpdateManifest.kt` | 解析 `update.json` 和 Release 列表（`org.json`） |
| `UpdatePolicy.kt` | 纯函数：渠道过滤、`versionCode` 比较、`minSdk`、忽略的版本、降级判断。是单元测试的重点 |
| `UpdateRepository.kt` | 调 GitHub API（ETag）、下载、校验，用 `StateFlow` 暴露状态机：Idle → Checking → Available → Downloading → Verifying → Ready → Installing → Failed/Done |
| `UpdateStore.kt` | DataStore：开关、渠道、仅 Wi-Fi、ETag、上次检查时间、忽略的版本 |
| `UpdateWorker.kt` | WorkManager 后台任务 |
| `UpdateInstaller.kt` | `PackageInstaller` session 和结果接收器 |
| `UiComponents.kt` | 设置分组、更新弹层、就绪横幅 |

- debug 构建：`BuildConfig.DEBUG` 为 true 时隐藏这一组设置，也不调度后台任务。这样本机调试包不会去拉正式签名的包。
- API 地址写成 `BuildConfig` 字段，测试时可以指向本地假服务器。

## 5. 测试

- **单元测试**（`UpdatePolicy`）：
  - 两个渠道的过滤
  - `versionName` 乱序但 `versionCode` 递增
  - 缺少 `update.json`、`channel` 和 `prerelease` 不一致
  - `minSdk` 过高、忽略的版本
  - 从测试版切到正式版时不降级
- **单元测试**（校验）：SHA-256 不匹配、包名不对、签名证书不一致（用测试证书签两个小 APK 作为夹具）。
- **仪器测试**：用 OkHttp `MockWebServer` 模拟 releases 接口，跑通「检查 → 下载 → 校验 → 拉起安装」。安装确认框由人工确认。
- **真机验收**：
  - 从「带更新器的版本 N」更新到「N+1 测试版」，再到「N+2 正式版」
  - 正在播放时不打断播放
  - 关闭自动更新后不再有后台请求

## 6. 风险

- **国内访问 GitHub 不稳定**：`api.github.com` 和 Release 资产的下载域名可能很慢或超时。要做重试和断点续传，失败时给出明确提示。需要的话，以后可以在 `update.json` 里加镜像地址，安全性仍然由 SHA-256 和签名校验兜底。
- **第一次过渡**：0.3.2 以及更早的版本没有更新器，要在 Release 说明里提示用户手动安装一次。
- **签名密钥**：更新器完全依赖签名证书保持不变。密钥一旦丢失或更换，所有用户都要卸载重装。

## 7. 待确认

1. 自动更新默认开还是关？（方案里写的是开）
2. 要不要系统通知？（要的话需要新增通知权限并向用户申请）
3. 下载完是否尽量静默安装（Android 12 及以上，在系统允许时），还是每次都让用户点确认？
4. 是否现在就预留镜像下载地址？

## 8. 分阶段

| 阶段 | 内容 | 发布 |
|---|---|---|
| P1 | workflow 生成 `update.json`；客户端手动检查、下载、校验、拉起安装；设置分组 | 测试版 |
| P2 | WorkManager 后台检查和下载、渠道切换、仅 Wi-Fi、就绪横幅、播放中不安装 | 测试版 → 正式版 |
| P3 | 可选：系统通知、静默安装、镜像地址 | 按需 |
